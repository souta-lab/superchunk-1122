package dev.superchunk.mixin.server;

import dev.superchunk.SuperChunkDiag;
import dev.superchunk.SuperChunkMod;
import dev.superchunk.gpu.OverworldGpuTerrain;
import dev.superchunk.scheduler.TerrainPrefetchPool;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.IChunkLoader;
import net.minecraft.world.gen.ChunkGeneratorEnd;
import net.minecraft.world.gen.ChunkGeneratorHell;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraft.world.gen.IChunkGenerator;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Wires {@link TerrainPrefetchPool} into {@code ChunkProviderServer} (Phase 1B).
 *
 * <p>Behaviour:
 * <ul>
 *   <li>After a chunk is provided, the ring of neighbours (config
 *       {@code worldgen.prefetchRadius}) is scheduled for Phase 1 generation on the
 *       prefetch pool, skipping positions already loaded or already on disk.</li>
 *   <li>When {@code provideChunk} is later asked for a prefetched position, the
 *       finished chunk is consumed: it is registered in {@code loadedChunks} and run
 *       through {@code onLoad} + {@code populate} on the server thread, exactly like
 *       the vanilla generated-chunk path — Phase 2 ({@code populate}) always stays
 *       on the server thread for mod compatibility.</li>
 *   <li>Positions that exist on disk are never consumed from the pool (the vanilla
 *       file load wins), and a position generated synchronously invalidates any
 *       in-flight prefetch for it.</li>
 *   <li>For the exact Overworld generator, newly scheduled positions are generated
 *       as one batch task under a single genLock hold: one GPU
 *       {@code generateBatch} dispatch up front, then each position is walked
 *       through {@code generateChunk} (design SUPERCHUNK-BATCHDESIGN-0035 §1.1).
 *       Hell/End keep the per-position callback.</li>
 * </ul>
 *
 * <p><b>Generator thread-safety:</b> vanilla generators mutate shared state
 * ({@code Random}, {@code depthBuffer}, structure maps) inside {@code generateChunk}.
 * All generation for one generator instance — pool workers and the server thread
 * alike — is therefore serialised on a per-generator {@link ReentrantLock} while
 * prefetch is active for that provider. The pool still overlaps generation with the
 * server thread's tick/populate/save work, and different dimensions generate in
 * parallel. Only the three exact vanilla generator classes are eligible; any custom
 * {@code IChunkGenerator} (or subclass) keeps the untouched vanilla path.
 */
@Mixin(ChunkProviderServer.class)
public abstract class ChunkProviderServerMixin {

    private static final Logger SUPERCHUNK_LOGGER = LogManager.getLogger("SuperChunk-Prefetch");

    private static final Map<IChunkGenerator, ReentrantLock> SUPERCHUNK_GEN_LOCKS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<ChunkProviderServer, TerrainPrefetchPool<Chunk>> SUPERCHUNK_POOLS =
            Collections.synchronizedMap(new WeakHashMap<>());
    // provideChunk genLock wait/hold stamps (q-0073 diag), HEAD -> RETURN.
    private static final ThreadLocal<long[]> SUPERCHUNK_PROVIDE_STAMPS = new ThreadLocal<>();

    @Shadow
    @Final
    public IChunkGenerator chunkGenerator;

    @Shadow
    @Final
    public IChunkLoader chunkLoader;

    @Shadow
    @Final
    public Long2ObjectMap<Chunk> loadedChunks;

    @Shadow
    @Final
    public WorldServer world;

    @Shadow
    public abstract Chunk getLoadedChunk(int x, int z);

    @Inject(method = "provideChunk", at = @At("HEAD"), cancellable = true)
    private void superchunk$provideChunkHead(int x, int z, CallbackInfoReturnable<Chunk> cir) {
        if (!superchunk$prefetchActive()) {
            return;
        }
        long waitStart = SuperChunkDiag.ENABLED ? System.nanoTime() : 0L;
        superchunk$genLock().lock();
        OverworldGpuTerrain.setGenLockHeld(true);
        if (SuperChunkDiag.ENABLED) {
            SUPERCHUNK_PROVIDE_STAMPS.set(new long[]{waitStart, System.nanoTime()});
        }
        if (this.getLoadedChunk(x, z) != null) {
            return; // vanilla loadChunk inside provideChunk returns it
        }
        TerrainPrefetchPool<Chunk> pool = superchunk$pool();
        if (pool == null) {
            return;
        }
        // A chunk that exists on disk must come from the file, never from prefetch.
        if (this.chunkLoader.isChunkGeneratedAt(x, z)) {
            SuperChunkDiag.leadForget(TerrainPrefetchPool.key(x, z));
            pool.invalidate(x, z);
            return;
        }
        // Priority pull-out (q-0074, narrowed q-0075): a synchronous request
        // for a position still accumulated in the coalescing pending queue
        // generates only that position on this thread (genLock already held,
        // reentrant in the generator wiring) and leaves the rest of pending
        // accumulating toward the threshold, so demand never waits out the
        // dwell, batches stay full-size, and the requested chunk lands in
        // the pool cache for the poll below.
        boolean urgent = pool.flushPendingFor(x, z);
        Optional<Chunk> prefetched = pool.poll(x, z);
        if (!urgent) {
            // Demand classification (q-0083 diag): cache-hit vs poll-miss
            // (dispatched but unfinished) vs undiscovered vanilla.
            SuperChunkDiag.leadDemand(TerrainPrefetchPool.key(x, z),
                    prefetched.isPresent() ? 0 : pool.isInFlightOrCached(x, z) ? 3 : 4, -1, 0);
        }
        if (prefetched.isPresent()) {
            Chunk chunk = prefetched.get();
            try {
                this.loadedChunks.put(TerrainPrefetchPool.key(x, z), chunk);
                chunk.onLoad();
                chunk.populate((ChunkProviderServer) (Object) this, this.chunkGenerator);
            } finally {
                SUPERCHUNK_PROVIDE_STAMPS.remove();
                OverworldGpuTerrain.setGenLockHeld(false);
                superchunk$genLock().unlock();
            }
            cir.setReturnValue(chunk);
        } else {
            // Vanilla will generate it synchronously under the same lock; make sure a
            // late prefetch result for this position can never be consumed afterwards.
            pool.invalidate(x, z);
        }
    }

    @Inject(method = "provideChunk", at = @At("RETURN"))
    private void superchunk$provideChunkReturn(int x, int z, CallbackInfoReturnable<Chunk> cir) {
        if (!superchunk$prefetchActive()) {
            return;
        }
        Chunk chunk = null;
        TerrainPrefetchPool<Chunk> pool = null;
        int radius = 0;
        try {
            chunk = cir.getReturnValue();
            pool = superchunk$pool();
            radius = SuperChunkMod.config().prefetchRadius();
        } finally {
            long[] stamps = SUPERCHUNK_PROVIDE_STAMPS.get();
            SUPERCHUNK_PROVIDE_STAMPS.remove();
            OverworldGpuTerrain.setGenLockHeld(false);
            superchunk$genLock().unlock();
            if (stamps != null) {
                SuperChunkDiag.recordProvide((stamps[1] - stamps[0]) / 1_000L,
                        SuperChunkDiag.usSince(stamps[1]));
            }
        }
        // Ring scan outside genLock (q-superchunk-port-0094, radius2-lite):
        // q-0084 radius2 paid the 25-offset known/cache judgement on every
        // provideChunk under the lock (holdSum 7.4x, GEN unfinished). The
        // scan still runs on this (server) thread — the only thread that
        // writes loadedChunks (vanilla provideChunk/unload and the HEAD
        // inject above; pool workers never touch the provider or the chunk
        // loader, they only generate under genLock) — so reading
        // loadedChunks/chunkLoader here introduces no new concurrency, it
        // only stops blocking worker generation behind the scan. Pool
        // structures are concurrent/synchronised internally, and a
        // threshold flush from enqueueCoalesced re-acquires genLock in the
        // batch wiring as before.
        if (chunk != null && pool != null && radius > 0) {
            pool.prefetch(x, z, radius, key -> {
                int px = (int) key;
                int pz = (int) (key >> 32);
                return this.loadedChunks.containsKey(key)
                        || this.chunkLoader.isChunkGeneratedAt(px, pz);
            });
        }
    }

    private boolean superchunk$prefetchActive() {
        if (!SuperChunkMod.config().prefetchEnabled()) {
            return false;
        }
        Class<?> genClass = this.chunkGenerator.getClass();
        return genClass == ChunkGeneratorOverworld.class
                || genClass == ChunkGeneratorHell.class
                || genClass == ChunkGeneratorEnd.class;
    }

    private ReentrantLock superchunk$genLock() {
        synchronized (SUPERCHUNK_GEN_LOCKS) {
            return SUPERCHUNK_GEN_LOCKS.computeIfAbsent(this.chunkGenerator, g -> new ReentrantLock());
        }
    }

    private TerrainPrefetchPool<Chunk> superchunk$pool() {
        ChunkProviderServer self = (ChunkProviderServer) (Object) this;
        synchronized (SUPERCHUNK_POOLS) {
            TerrainPrefetchPool<Chunk> pool = SUPERCHUNK_POOLS.get(self);
            if (pool == null) {
                ReentrantLock lock = superchunk$genLock();
                IChunkGenerator generator = this.chunkGenerator;
                TerrainPrefetchPool.BatchGenerator<Chunk> batch = null;
                if (generator.getClass() == ChunkGeneratorOverworld.class) {
                    // Batch wiring (design SUPERCHUNK-BATCHDESIGN-0035 §1.3-C):
                    // only the exact Overworld generator gets the batch form.
                    // One genLock hold covers the whole session — the single
                    // generateBatch dispatch up front, then every position is
                    // walked through generateChunk under that same hold, where
                    // tryGenerate consumes the precomputed slices. When
                    // batchPrefetchTerrain declines (returns false) nothing was
                    // stored, so the walk naturally falls back to the existing
                    // per-position path for every position. Leftover slices are
                    // dropped in finally so an aborted session can never leak
                    // stale entries into a later one.
                    ChunkGeneratorOverworld overworld = (ChunkGeneratorOverworld) generator;
                    batch = positions -> {
                        long waitStart = System.nanoTime();
                        lock.lock();
                        long holdStart = System.nanoTime();
                        OverworldGpuTerrain.setGenLockHeld(true);
                        try {
                            boolean batched =
                                    OverworldGpuTerrain.batchPrefetchTerrain(overworld, positions);
                            long phaseCStart = System.nanoTime();
                            Map<Long, Chunk> results = new HashMap<>();
                            for (int[] pos : positions) {
                                try {
                                    Chunk chunk = generator.generateChunk(pos[0], pos[1]);
                                    if (chunk != null) {
                                        results.put(TerrainPrefetchPool.key(pos[0], pos[1]), chunk);
                                    }
                                } catch (RuntimeException e) {
                                    // Isolate per position (mirrors the
                                    // per-position path): the position is
                                    // simply absent from the result map, so
                                    // the pool completes it with no result and
                                    // it stays reschedulable.
                                    SUPERCHUNK_LOGGER.warn(
                                            "Prefetch batch generation failed at ({}, {}); position left unscheduled",
                                            pos[0], pos[1], e);
                                }
                            }
                            if (SuperChunkDiag.ENABLED) {
                                SuperChunkDiag.LOGGER.info(
                                        "genlock site=batch wait_us={} hold_us={} C_us={} n={} batched={} thread={}",
                                        (holdStart - waitStart) / 1_000L,
                                        SuperChunkDiag.usSince(holdStart),
                                        SuperChunkDiag.usSince(phaseCStart),
                                        positions.size(), batched,
                                        Thread.currentThread().getName());
                            }
                            return results;
                        } finally {
                            OverworldGpuTerrain.clearPrecomputed();
                            OverworldGpuTerrain.setGenLockHeld(false);
                            lock.unlock();
                        }
                    };
                }
                pool = new TerrainPrefetchPool<>(
                        SuperChunkMod.config().worldgenThreads(),
                        256,
                        (gx, gz) -> {
                            long waitStart = System.nanoTime();
                            lock.lock();
                            long holdStart = System.nanoTime();
                            OverworldGpuTerrain.setGenLockHeld(true);
                            try {
                                return generator.generateChunk(gx, gz);
                            } finally {
                                OverworldGpuTerrain.setGenLockHeld(false);
                                lock.unlock();
                                if (SuperChunkDiag.ENABLED) {
                                    SuperChunkDiag.LOGGER.info(
                                            "genlock site=single wait_us={} hold_us={} thread={}",
                                            (holdStart - waitStart) / 1_000L,
                                            SuperChunkDiag.usSince(holdStart),
                                            Thread.currentThread().getName());
                                }
                            }
                        },
                        batch,
                        // Coalescing only pays when the GPU batch path is on;
                        // with GPU off it would be pure prefetch delay.
                        SuperChunkMod.config().gpuConfig().enabled()
                                ? SuperChunkMod.config().gpuConfig().coalesceThreshold() : 0,
                        SuperChunkMod.config().gpuConfig().coalesceDwellMs(),
                        SuperChunkMod.config().gpuConfig().coalesceCap(),
                        Math.max(1, Math.min(SuperChunkMod.config().gpuConfig().batchLimit(), 128)));
                SUPERCHUNK_POOLS.put(self, pool);
            }
            return pool;
        }
    }
}
