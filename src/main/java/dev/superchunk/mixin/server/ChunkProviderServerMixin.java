package dev.superchunk.mixin.server;

import dev.superchunk.SuperChunkDiag;
import dev.superchunk.SuperChunkMod;
import dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem;
import dev.superchunk.gpu.OverworldGpuTerrain;
import dev.superchunk.scheduler.ColorWaveScheduler;
import dev.superchunk.scheduler.PopulateAnchor;
import dev.superchunk.scheduler.PopulatePool;
import dev.superchunk.worldgen.CascadingPopulatingState;
import dev.superchunk.worldgen.ChunkRegionLock;
import dev.superchunk.worldgen.ParallelOverworldGenerator;
import dev.superchunk.scheduler.PopulatePoolRegistry;
import dev.superchunk.scheduler.TerrainPrefetchPool;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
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
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.util.math.ChunkPos;
import org.spongepowered.asm.mixin.Unique;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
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
 *       the vanilla generated-chunk path — Phase 2 ({@code populate}) stays on the
 *       server thread for mod compatibility unless q-0243
 *       {@code worldgen.populateParallel} is on, in which case the consumption
 *       path submits populate to a {@link PopulatePool} worker and joins it
 *       before the chunk is returned (see below).</li>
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
 *
 * <p><b>Parallel populate</b> (q-0243 Phase1 transcription 2026-12-13. Verified on 1.12.2.):
 * upstream C2ME runs decoration on worker threads and joins at the point of
 * use. With {@code worldgen.populateParallel} on, the HEAD consumption path
 * submits {@code chunk.populate(...)} to a per-provider {@link PopulatePool}
 * (guarded by {@code chunk.isPopulated()} plus the pool's per-key dedup),
 * joins the chunk after releasing genLock and again — together with its 3x3
 * populate neighbourhood — at the RETURN inject, and pre-submits populate
 * for already-loaded unpopulated neighbours at RETURN so later demand finds
 * it done. Workers serialise on the same per-generator genLock as Phase 1
 * generation. Off (default) the direct server-thread call is unchanged.
 */
@Mixin(ChunkProviderServer.class)
public abstract class ChunkProviderServerMixin {

    private static final Logger SUPERCHUNK_LOGGER = LogManager.getLogger("SuperChunk-Prefetch");

    private static final Map<IChunkGenerator, ReentrantLock> SUPERCHUNK_GEN_LOCKS =
            Collections.synchronizedMap(new WeakHashMap<>());
    // q-superchunk-port-0315: genLock granularity split for the legacy
    // PopulatePool path. Per-generator ParallelOverworldGenerator (worker
    // clones with private rand, canonical synchronized structure generators)
    // plus a per-provider 3x3 ChunkRegionLock replace the single genLock
    // around chunk.populate(...) — the same shape ChunkSystem.runPopulate
    // already uses. Census (RESULT-2026-12-16 §1 of lane sc-populate0315):
    // every populate stage either uses only the passed rand + world writes
    // inside the 3x3 neighbourhood, or goes through MapGenStructure's own
    // synchronized generateStructure. Generators that are not the exact
    // ChunkGeneratorOverworld, or whose clone setup declines, keep the
    // genLock path unchanged (stand-down).
    private static final Map<IChunkGenerator, ParallelOverworldGenerator> SUPERCHUNK_PARALLEL_POPULATE =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final java.util.Set<IChunkGenerator> SUPERCHUNK_PARALLEL_POPULATE_DECLINED =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private static final Map<ChunkProviderServer, ChunkRegionLock> SUPERCHUNK_POPULATE_REGION_LOCKS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<ChunkProviderServer, TerrainPrefetchPool<Chunk>> SUPERCHUNK_POOLS =
            Collections.synchronizedMap(new WeakHashMap<>());
    // Populate pools live in PopulatePoolRegistry (pop254 §6 #5): the
    // registry owns their close path, which SuperChunkMod drives from
    // world unload / server stopping.
    // C2ME chunk system (2026-12-13): one ChunkSystem per provider, created
    // lazily on the first eligible provideChunk. When worldgen.chunkSystem
    // is on, the chunk system serves provideChunk outright and the
    // prefetch/populate wiring below stays dormant for that provider.
    private static final Map<ChunkProviderServer, ChunkSystem> SUPERCHUNK_CHUNK_SYSTEMS =
            Collections.synchronizedMap(new WeakHashMap<>());
    // provideChunk genLock wait/hold stamps (q-0073 diag), HEAD -> RETURN.
    private static final ThreadLocal<long[]> SUPERCHUNK_PROVIDE_STAMPS = new ThreadLocal<>();

    @Shadow
    @Final
    public IChunkGenerator chunkGenerator;

    @Shadow
    @Final
    public IChunkLoader chunkLoader;

    // @Mutable: the <init> inject below swaps the map for a synchronised
    // wrapper when parallel populate is on (pop254 §6 #1).
    @Shadow
    @Final
    @Mutable
    public Long2ObjectMap<Chunk> loadedChunks;

    @Shadow
    @Final
    public WorldServer world;

    @Shadow
    public abstract Chunk getLoadedChunk(int x, int z);

    @Shadow
    private void saveChunkData(Chunk chunkIn) {
        throw new AssertionError();
    }

    /**
     * pop254 §6 #1 (loadedChunks race): with {@code worldgen.populateParallel}
     * on, populate workers call vanilla {@code Chunk.populate}, whose
     * neighbour lookups are bare {@code get}s on the provider's
     * {@code Long2ObjectOpenHashMap} while the server thread keeps
     * {@code put}/{@code remove}-ing on it (provideChunk / loadChunk / tick
     * unload) — an unsynchronised open-hash map under concurrent mutation
     * can corrupt or spin. Swap the map for fastutil's synchronised wrapper
     * at construction time (before any other thread can hold the provider),
     * so every access path — vanilla's own, this mixin's, and any direct
     * field access — gets per-call atomicity. When the flag is off the map
     * stays the exact vanilla instance and behaviour is unchanged.
     */
    @Unique
    private final long[] superchunk$chunkCacheKeys = new long[] {
            Long.MIN_VALUE, Long.MIN_VALUE, Long.MIN_VALUE, Long.MIN_VALUE
    };

    @Unique
    private final Chunk[] superchunk$chunkCacheVals = new Chunk[4];

    @Unique
    private Thread superchunk$serverThread;

    @Unique
    private void superchunk$invalidateChunkCache() {
        Arrays.fill(this.superchunk$chunkCacheKeys, Long.MIN_VALUE);
        Arrays.fill(this.superchunk$chunkCacheVals, null);
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void superchunk$synchronizeLoadedChunks(WorldServer worldIn, IChunkLoader chunkLoaderIn,
                                                     IChunkGenerator chunkGeneratorIn, CallbackInfo ci) {
        this.superchunk$serverThread = Thread.currentThread();
        if (SuperChunkMod.config().populateParallel()) {
            this.loadedChunks = Long2ObjectMaps.synchronize(new Long2ObjectOpenHashMap<Chunk>(this.loadedChunks));
        }
    }

    @Inject(method = "getLoadedChunk", at = @At("HEAD"), cancellable = true)
    private void superchunk$getLoadedChunkHead(int x, int z, CallbackInfoReturnable<Chunk> cir) {
        if (Thread.currentThread() == this.superchunk$serverThread) {
            long key = ChunkPos.asLong(x, z);
            int slot = ((int) (key ^ (key >>> 32))) & 3;
            if (this.superchunk$chunkCacheKeys[slot] == key) {
                Chunk cached = this.superchunk$chunkCacheVals[slot];
                if (cached != null && cached.isLoaded()) {
                    cir.setReturnValue(cached);
                }
            }
        }
    }

    @Inject(method = "getLoadedChunk", at = @At("RETURN"))
    private void superchunk$getLoadedChunkReturn(int x, int z, CallbackInfoReturnable<Chunk> cir) {
        Chunk result = cir.getReturnValue();
        if (result != null && Thread.currentThread() == this.superchunk$serverThread) {
            long key = ChunkPos.asLong(x, z);
            int slot = ((int) (key ^ (key >>> 32))) & 3;
            this.superchunk$chunkCacheKeys[slot] = key;
            this.superchunk$chunkCacheVals[slot] = result;
        }
    }

    @Inject(method = "chunkExists", at = @At("HEAD"), cancellable = true)
    private void superchunk$chunkExistsHead(int x, int z, CallbackInfoReturnable<Boolean> cir) {
        if (Thread.currentThread() == this.superchunk$serverThread) {
            long key = ChunkPos.asLong(x, z);
            int slot = ((int) (key ^ (key >>> 32))) & 3;
            if (this.superchunk$chunkCacheKeys[slot] == key) {
                Chunk cached = this.superchunk$chunkCacheVals[slot];
                if (cached != null && cached.isLoaded()) {
                    cir.setReturnValue(Boolean.TRUE);
                }
            }
        }
    }

    @Inject(method = "queueUnloadAll", at = @At("HEAD"))
    private void superchunk$queueUnloadAllHead(CallbackInfo ci) {
        this.superchunk$invalidateChunkCache();
    }

    @Inject(method = "provideChunk", at = @At("HEAD"), cancellable = true)
    private void superchunk$provideChunkHead(int x, int z, CallbackInfoReturnable<Chunk> cir) {
        Chunk loaded = this.getLoadedChunk(x, z);
        if (loaded != null) {
            cir.setReturnValue(loaded);
            return;
        }
        if (superchunk$chunkSystemActive()) {
            ChunkSystem system = superchunk$chunkSystem();
            if (system != null) {
                // The chunk system runs the whole provideChunk contract
                // (demand + helping) and returns the registered chunk.
                // setReturnValue cancels the vanilla body; as with the
                // prefetch consumption path below, the RETURN inject does
                // not fire for a HEAD-cancelled call.
                cir.setReturnValue(system.provideChunk(x, z));
                return;
            }
        }
        if (!superchunk$prefetchActive()) {
            return;
        }
        // Blocker #6 (q-0293, integrated by q-superchunk-port-0300 from
        // 31e6f21): provideChunk re-entered while this thread already holds
        // genLock (a PopulatePool worker inside superchunk$runPopulate ->
        // chunk.populate -> decoration neighbour access). Captured BEFORE
        // this call's own lock() so holdCount reflects only outer holds.
        // A reentrant call must never submit+join populate work: the joined
        // task needs genLock, which this thread still holds after its own
        // HEAD unlock (holdCount stays >= 1). Reentrant calls run populate
        // synchronously on this thread, exactly like vanilla.
        boolean reentrantProvide = superchunk$genLock().getHoldCount() > 0;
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
            // Parallel populate: submit instead of the direct call and join
            // below, after genLock is released (the worker needs genLock).
            // isPopulated() is the isTerrainPopulated-equivalent guard; the
            // pool's per-key dedup covers the in-flight window beyond it.
            boolean populateSubmitted = !reentrantProvide
                    && SuperChunkMod.config().populateParallel()
                    && !chunk.isPopulated();
            // K2 fix Layer 1, Site C (q-superchunk-port-0512; design
            // qp-sc0510-1032 section 3.1): provideChunk is re-entered by
            // populate workers, and an off-thread consumption here would
            // run Chunk.onLoad (and its loadEntities duplicate-UUID
            // branch) off the server thread. When off the server thread
            // (and the defer flag is on), publish the chunk and defer
            // the whole activation — onLoad then populate, in vanilla
            // order — to the server thread's next tick head via
            // PendingChunkActivations; the populate-pool submit/inline
            // decision is likewise deferred to drain time. The
            // server-thread path below is unchanged.
            boolean deferActivation = Thread.currentThread() != this.superchunk$serverThread
                    && SuperChunkMod.config().deferEntityLoads();
            try {
                this.loadedChunks.put(TerrainPrefetchPool.key(x, z), chunk);
                if (deferActivation) {
                    dev.superchunk.server.PendingChunkActivations.forWorld(this.world)
                            .offer(chunk, true, (ChunkProviderServer) (Object) this, this.chunkGenerator, null);
                } else {
                    SuperChunkDiag.recordK2OnLoad(SuperChunkDiag.ONLOAD_SITEC,
                            Thread.currentThread() == this.superchunk$serverThread);
                    chunk.onLoad();
                    if (populateSubmitted) {
                        superchunk$submitPopulate(superchunk$populatePool(), chunk, x, z);
                    } else {
                        chunk.populate((ChunkProviderServer) (Object) this, this.chunkGenerator);
                    }
                }
            } finally {
                SUPERCHUNK_PROVIDE_STAMPS.remove();
                OverworldGpuTerrain.setGenLockHeld(false);
                superchunk$genLock().unlock();
            }
            if (populateSubmitted && !superchunk$genLock().isHeldByCurrentThread()) {
                // Join before the chunk leaves provideChunk, with genLock
                // released so the worker can run. This also covers the case
                // where a RETURN inject does not fire for a HEAD-cancelled
                // call; the RETURN inject joins again (no-op once joined).
                // The isHeldByCurrentThread guard is the deadlock rule for
                // every populate join (see the RETURN handler): a thread
                // that still holds genLock through an OUTER frame (batch
                // generation session, a populate worker's runPopulate)
                // must never wait on populate futures, because the workers
                // need that same lock to run.
                PopulatePool populatePool = superchunk$populatePoolIfPresent();
                if (populatePool != null) {
                    // Wave-ordered consumption (q-superchunk-port-0449):
                    // even the single HEAD-consumed chunk goes through
                    // runWaveOrderedHeld (a one-key wave) so every
                    // populateParallel consumption point shares the same
                    // deterministic colour-wave path. The held entry the
                    // submit above created is coalesced onto, not
                    // re-executed.
                    Map<Long, PopulatePool.PopulateTask> headWave = new LinkedHashMap<>();
                    headWave.put(TerrainPrefetchPool.key(x, z), () -> superchunk$runPopulate(chunk));
                    populatePool.runWaveOrderedHeld(headWave, ColorWaveScheduler.Mode.NINE,
                            key -> () -> chunk.isPopulated() || this.getLoadedChunk(x, z) != chunk);
                }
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
        // scan runs on this (server) thread; generation workers never touch
        // the provider or the chunk loader (they only generate under
        // genLock). Populate workers are the exception when
        // worldgen.populateParallel is on: vanilla Chunk.populate reads
        // loadedChunks through getLoadedChunk and the failure eviction in
        // superchunk$runPopulate removes from it — which is exactly why
        // the <init> inject above swaps loadedChunks for the synchronised
        // wrapper in that configuration (pop254 §6 #1). Pool structures
        // are concurrent/synchronised internally, and a threshold flush
        // from enqueueCoalesced re-acquires genLock in the batch wiring
        // as before.
        // Parallel populate join point: genLock was released in the finally
        // above, so workers can run. Join this chunk and its 3x3 populate
        // neighbourhood (entries only exist for chunks submitted from the
        // HEAD consumption path or pre-submitted below; anything else is a
        // no-op), then pre-submit populate for already-loaded neighbours
        // that are not populated yet so later demand joins a finished task.
        // A populate failure is held back until after the ring prefetch
        // below, then rethrown — mirroring vanilla, where a synchronous
        // populate failure propagates out of provideChunk.
        Throwable populateFailure = null;
        // Deadlock rule (found by the first populateParallel=ON real run,
        // thread dump 2026-12-13): the finally above releases only THIS
        // call's genLock hold. When provideChunk runs nested inside an
        // outer genLock hold on the same thread — a prefetch batch session
        // whose generateChunk cascades through World.getChunk into a
        // nested provideChunk (MapGenCaves biome lookup), or a populate
        // worker's own decoration cascade — the join below would wait on
        // populate futures whose workers are blocked on that very lock:
        // a lock-order inversion (genLock -> join -> genLock). Skipping
        // the join + pre-submit in that case is sound: the chunk is being
        // consumed by the generation machinery itself, not handed out,
        // and the outermost provideChunk / HEAD consumption for the same
        // position joins normally once the lock is fully released.
        if (chunk != null && SuperChunkMod.config().populateParallel()
                && !superchunk$genLock().isHeldByCurrentThread()) {
            PopulatePool populatePool = superchunk$populatePoolIfPresent();
            if (populatePool != null) {
                // Wave-ordered consumption (q-superchunk-port-0449): the
                // centre chunk plus its 3x3 populate neighbourhood are
                // offered as one task map and consumed through
                // runWaveOrderedHeld(NINE) — same-colour chunks (whose
                // legacy 3x3 write sets are disjoint) run in parallel,
                // colours run as sequential waves in ascending order, so
                // overlapping writes interleave deterministically
                // regardless of which provideChunk offered them first.
                // This replaces the previous free-running shape (joinAll
                // over whatever entries existed + per-neighbour held
                // pre-submits whose execution order was scheduler luck).
                // The held form keeps the frontier re-scan protection:
                // a key that stays unpopulated after its run keeps its
                // held entry, and later RETURN scans coalesce onto it
                // instead of re-executing a no-op populate. Entries the
                // HEAD consumption path already submitted are coalesced
                // onto in the same way. Mode is NINE: FOUR additionally
                // requires single-anchor confinement
                // (PopulateAnchor, installed by superchunk$runPopulate)
                // plus its own bit-exact gate, and stays unused until
                // that gate passes.
                Map<Long, PopulatePool.PopulateTask> waveTasks = new LinkedHashMap<>();
                Map<Long, Chunk> waveChunks = new HashMap<>();
                Map<Long, int[]> wavePositions = new HashMap<>();
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        int px = x + dx;
                        int pz = z + dz;
                        Chunk target = (dx == 0 && dz == 0) ? chunk : this.getLoadedChunk(px, pz);
                        if (target != null && !target.isPopulated()) {
                            long key = TerrainPrefetchPool.key(px, pz);
                            waveTasks.put(key, () -> superchunk$runPopulate(target));
                            waveChunks.put(key, target);
                            wavePositions.put(key, new int[]{px, pz});
                        }
                    }
                }
                if (!waveTasks.isEmpty()) {
                    try {
                        populatePool.runWaveOrderedHeld(waveTasks, ColorWaveScheduler.Mode.NINE,
                                key -> {
                                    Chunk target = waveChunks.get(key);
                                    int[] pos = wavePositions.get(key);
                                    return () -> target.isPopulated()
                                            || this.getLoadedChunk(pos[0], pos[1]) != target;
                                });
                    } catch (Throwable t) {
                        populateFailure = t;
                    }
                }
            }
        }
        if (chunk != null && pool != null && radius > 0) {
            pool.prefetch(x, z, radius, key -> {
                int px = (int) key;
                int pz = (int) (key >> 32);
                return this.loadedChunks.containsKey(key)
                        || this.chunkLoader.isChunkGeneratedAt(px, pz);
            });
        }
        if (populateFailure != null) {
            if (populateFailure instanceof RuntimeException) {
                throw (RuntimeException) populateFailure;
            }
            if (populateFailure instanceof Error) {
                throw (Error) populateFailure;
            }
            throw new java.util.concurrent.CompletionException(populateFailure);
        }
    }

    /**
     * PopulatedSaveGuard caller-side exclusion (q-superchunk-port-0433,
     * PREREG-0432 §2): replaces the {@code IChunkLoader.saveChunk} call
     * inside vanilla {@code saveChunkData}. Order inside the handler is
     * the registered one — phase trace first, then the guard decision,
     * then either the original call or (strict skip) no call at all.
     * The old form cancelled a non-cancellable HEAD inject into
     * {@code saveChunk} and crashed the server with
     * {@code CancellationException} (q-superchunk-port-0431); this form
     * uses no cancel mechanism. {@code saveChunkData} is the only
     * caller of {@code saveChunk} in vanilla 1.12.2 (PREREG-0432
     * §2-2-3 census), so the trace snapshot taken here is the only one
     * per save attempt, skipped attempts included.
     * {@code saveChunkExtraData} is untouched, as in the old form.
     */
    @Redirect(method = "saveChunkData", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/chunk/storage/IChunkLoader;saveChunk(Lnet/minecraft/world/World;Lnet/minecraft/world/chunk/Chunk;)V"))
    private void superchunk$guardedSaveChunk(IChunkLoader loader, net.minecraft.world.World world,
                                             Chunk chunk) throws java.io.IOException,
            net.minecraft.world.MinecraftException {
        dev.superchunk.chunkio.PopulatedSaveGuardSupport.superchunk$recordTraceIfEnabled(world, chunk);
        String skipReason = dev.superchunk.chunkio.PopulatedSaveGuardSupport
                .superchunk$skipReason(world, chunk);
        if (skipReason == null) {
            loader.saveChunk(world, chunk);
            return;
        }
        // Skipped: the original call is simply not made. Vanilla clears
        // the modified flag in saveChunks right after saveChunkData
        // returns (PREREG-0432 §2-2-5, point V1), so mark the chunk
        // modified here and again from the saveChunks RETURN hook below.
        chunk.setModified(true);
    }

    /**
     * Point V1 companion: {@code saveChunks} calls
     * {@code chunk.setModified(false)} immediately after every
     * {@code saveChunkData} return, including guard-skipped chunks.
     * Re-mark every chunk the guard skipped during this wave so it
     * stays dirty and the next save wave retries it.
     *
     * <p>Shutdown drain (q-superchunk-port-0583): when {@code all} is
     * {@code true} and the server is stopping, there is no subsequent
     * save wave; drain the skipped chunks with fresh wave budgets (and
     * a bounded last-resort force-save fallback) so no dirty chunk is
     * lost on shutdown.
     */
    @Inject(method = "saveChunks", at = @At("RETURN"))
    private void superchunk$restoreSkippedDirty(boolean all, CallbackInfoReturnable<Boolean> cir) {
        List<Chunk> skipped = dev.superchunk.chunkio.PopulatedSaveGuardSupport
                .superchunk$drainSkippedChunks();
        if (skipped.isEmpty()) {
            return;
        }
        for (Chunk chunk : skipped) {
            chunk.setModified(true);
        }
        if (all && dev.superchunk.chunkio.PopulatedSaveGuardSupport
                .superchunk$isShuttingDown(this.world)) {
            dev.superchunk.chunkio.PopulatedSaveGuardSupport
                    .superchunk$drainSkippedOnShutdown(skipped, this::saveChunkData);
        }
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void superchunk$chunkSystemTickHead(CallbackInfoReturnable<Boolean> cir) {
        this.superchunk$invalidateChunkCache();
        ChunkSystem system = superchunk$chunkSystemIfPresent();
        if (system != null) {
            system.onTickStart();
        }
    }

    @Inject(method = "tick", at = @At("RETURN"))
    private void superchunk$chunkSystemTickReturn(CallbackInfoReturnable<Boolean> cir) {
        this.superchunk$invalidateChunkCache();
        ChunkSystem system = superchunk$chunkSystemIfPresent();
        if (system != null) {
            system.onTickEnd();
        }
    }

    private boolean superchunk$chunkSystemActive() {
        if (!SuperChunkMod.config().chunkSystemEnabled()) {
            return false;
        }
        Class<?> genClass = this.chunkGenerator.getClass();
        return genClass == ChunkGeneratorOverworld.class
                || genClass == ChunkGeneratorHell.class
                || genClass == ChunkGeneratorEnd.class;
    }

    private ChunkSystem superchunk$chunkSystem() {
        ChunkProviderServer self = (ChunkProviderServer) (Object) this;
        synchronized (SUPERCHUNK_CHUNK_SYSTEMS) {
            ChunkSystem system = SUPERCHUNK_CHUNK_SYSTEMS.get(self);
            if (system == null) {
                system = new ChunkSystem(self, this.world, this.chunkGenerator, this.chunkLoader,
                        this.loadedChunks, superchunk$genLock(),
                        SuperChunkMod.config().worldgenThreads(),
                        SuperChunkMod.config().prefetchRadius());
                SUPERCHUNK_CHUNK_SYSTEMS.put(self, system);
                dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystems.register(system);
            }
            return system;
        }
    }

    /** Existing chunk system or null — the tick path must not create one for providers that never use it. */
    private ChunkSystem superchunk$chunkSystemIfPresent() {
        ChunkProviderServer self = (ChunkProviderServer) (Object) this;
        synchronized (SUPERCHUNK_CHUNK_SYSTEMS) {
            return SUPERCHUNK_CHUNK_SYSTEMS.get(self);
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

    // ---- Parallel populate (q-0243 Phase1 transcription 2026-12-13. Verified on 1.12.2.) ----

    private PopulatePool superchunk$populatePool() {
        ChunkProviderServer self = (ChunkProviderServer) (Object) this;
        return PopulatePoolRegistry.getOrCreate(self, () -> SuperChunkMod.config().populateThreads());
    }

    /** Existing pool or null — peeking must not create threads on the RETURN path when nothing was ever submitted. */
    private PopulatePool superchunk$populatePoolIfPresent() {
        ChunkProviderServer self = (ChunkProviderServer) (Object) this;
        return PopulatePoolRegistry.peek(self);
    }

    /**
     * Submits {@code chunk.populate(...)} for {@code (x, z)} unless the chunk
     * is already populated. The worker re-checks the populated flag under
     * genLock before decorating, and the pool dedups by key while an entry
     * is tracked, so populate cannot run twice for the same chunk object.
     *
     * <p>The submission is <i>held</i> ({@link PopulatePool#submitHeld}):
     * the RETURN scan above re-offers every loaded unpopulated neighbour on
     * every provideChunk, and a frontier chunk whose populate ran but which
     * still does not report populated (its light flag is set later) used to
     * be re-executed on every scan (~75M no-op runs in one measured
     * session — the blocker that kept {@code worldgen.populateParallel}
     * default-off). The hold releases when this exact chunk object reports
     * populated or stops being the loaded chunk at its position (unloaded
     * / evicted after a failure / replaced), so a genuinely new populate
     * opportunity is never suppressed.
     */
    private void superchunk$submitPopulate(PopulatePool pool, Chunk chunk, int x, int z) {
        if (chunk.isPopulated()) {
            return;
        }
        pool.submitHeld(TerrainPrefetchPool.key(x, z), () -> superchunk$runPopulate(chunk),
                () -> chunk.isPopulated() || this.getLoadedChunk(x, z) != chunk);
    }

    @Unique
    private ParallelOverworldGenerator superchunk$parallelPopulate() {
        IChunkGenerator gen = this.chunkGenerator;
        if (gen == null || gen.getClass() != ChunkGeneratorOverworld.class
                || SUPERCHUNK_PARALLEL_POPULATE_DECLINED.contains(gen)) {
            return null;
        }
        ParallelOverworldGenerator parallel = SUPERCHUNK_PARALLEL_POPULATE.get(gen);
        if (parallel == null) {
            synchronized (SUPERCHUNK_PARALLEL_POPULATE) {
                parallel = SUPERCHUNK_PARALLEL_POPULATE.get(gen);
                if (parallel == null && !SUPERCHUNK_PARALLEL_POPULATE_DECLINED.contains(gen)) {
                    parallel = ParallelOverworldGenerator.tryCreate(gen);
                    if (parallel == null) {
                        SUPERCHUNK_PARALLEL_POPULATE_DECLINED.add(gen);
                    } else {
                        SUPERCHUNK_PARALLEL_POPULATE.put(gen, parallel);
                    }
                }
            }
        }
        return parallel;
    }

    @Unique
    private ChunkRegionLock superchunk$populateRegionLock() {
        ChunkProviderServer self = (ChunkProviderServer) (Object) this;
        synchronized (SUPERCHUNK_POPULATE_REGION_LOCKS) {
            return SUPERCHUNK_POPULATE_REGION_LOCKS.computeIfAbsent(self, p -> new ChunkRegionLock());
        }
    }

    private void superchunk$runPopulate(Chunk chunk) {
        if (chunk.isPopulated()) {
            return;
        }
        // Single-anchor confinement (q-superchunk-port-0449): every
        // populate run through this wiring carries its chunk as the
        // thread's PopulateAnchor for the whole run (restored in the
        // finally blocks below, including the throwing paths), so the
        // write-confinement contract that FOUR requires is installed at
        // the one funnel all parallel populates pass through. The anchor
        // is discipline/context only under NINE — it does not change
        // which writes vanilla populate performs.
        int[] prevAnchor = PopulateAnchor.push(chunk.x, chunk.z);
        try {
            superchunk$runPopulateAnchored(chunk);
        } finally {
            PopulateAnchor.pop(prevAnchor);
        }
    }

    private void superchunk$runPopulateAnchored(Chunk chunk) {
        ParallelOverworldGenerator parallel = superchunk$parallelPopulate();
        if (parallel != null) {
            // Split-lock path: no genLock. The worker clone's private rand is
            // re-seeded per populate(x, z) call by vanilla itself, the shared
            // structure generators serialise on their own monitors, and the
            // 3x3 region lock covers the world-write neighbourhood that
            // Chunk.populate cascades into.
            ChunkRegionLock regionLock = superchunk$populateRegionLock();
            int[] stripes = regionLock.lockRegion(chunk.x, chunk.z);
            ChunkPos prevPopulating = CascadingPopulatingState.get();
            try {
                if (!chunk.isPopulated()) {
                    chunk.populate((ChunkProviderServer) (Object) this, parallel.workerGenerator());
                }
            } catch (RuntimeException | Error e) {
                superchunk$evictFailedPopulate(chunk);
                throw e;
            } finally {
                CascadingPopulatingState.set(prevPopulating);
                regionLock.unlockRegion(stripes);
            }
            return;
        }
        ReentrantLock lock = superchunk$genLock();
        lock.lock();
        OverworldGpuTerrain.setGenLockHeld(true);
        try {
            if (!chunk.isPopulated()) {
                chunk.populate((ChunkProviderServer) (Object) this, this.chunkGenerator);
            }
        } catch (RuntimeException | Error e) {
            superchunk$evictFailedPopulate(chunk);
            throw e;
        } finally {
            OverworldGpuTerrain.setGenLockHeld(false);
            lock.unlock();
        }
    }

    @Unique
    private void superchunk$evictFailedPopulate(Chunk chunk) {
        // pop254 §6 #2: a failed populate must not leave a permanently
        // undecorated chunk in loadedChunks (later provideChunk calls
        // would return it as-is with no retry). Evict only if the map
        // still points at this exact chunk object, then propagate.
        // This get/remove pair runs on a populate worker: the map is
        // the synchronised wrapper whenever populateParallel is on
        // (§6 #1), and the identity check keeps a lost race benign
        // (worst case the failed chunk is re-provided later).
        long key = TerrainPrefetchPool.key(chunk.x, chunk.z);
        if (this.loadedChunks.get(key) == chunk) {
            this.loadedChunks.remove(key);
        }
    }
}
