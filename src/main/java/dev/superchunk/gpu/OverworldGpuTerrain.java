package dev.superchunk.gpu;

import dev.superchunk.SuperChunkDiag;
import dev.superchunk.SuperChunkMod;
import dev.superchunk.gpu.Mc1122OverworldParams.OctaveTables;
import dev.superchunk.gpu.Mc1122OverworldParams.Settings;
import dev.superchunk.worldgen.FastChunkBuilder;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.world.World;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeProvider;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import net.minecraft.world.gen.ChunkGeneratorSettings;
import net.minecraft.world.gen.NoiseGeneratorImproved;
import net.minecraft.world.gen.NoiseGeneratorOctaves;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static dev.superchunk.gpu.Mc1122OverworldParams.BIOME_GRID_SIZE;
import static dev.superchunk.gpu.Mc1122OverworldParams.HEIGHTMAP_SIZE;
import static dev.superchunk.gpu.Mc1122OverworldParams.PRIMER_SIZE;
import static dev.superchunk.gpu.Mc1122OverworldParams.TOTAL_OCTAVES;

/** Owns one Overworld GPU batcher for the active generator. */
public final class OverworldGpuTerrain {

    private static ChunkGeneratorOverworld owner;
    private static World world;
    private static NoiseGeneratorOctaves depthSource;
    private static GpuTerrainBatcher batcher;
    private static boolean disabled;
    private static boolean dispatched;

    // Phase 2C batching queue (docs/SUPERCHUNK-PHASE2B-GPU7-PC-2026-12-05.md):
    // setBlocksInChunk is synchronous, so callers accumulate here and the caller
    // that fills the batch (or whose wait expires the window) dispatches one
    // generateBatch for everyone. A K=1 dispatch measured slower than vanilla
    // (2.442 ms vs 1.710 ms/chunk); K=2 first wins and K=32 is optimal, hence
    // GpuConfig batchLimit=32 / batchWindowMicros=500 as the accumulation shape.
    private static final Object BATCH_LOCK = new Object();

    // q-superchunk-port-0315 GPU warmup state (see warmupAsync).
    private static final java.util.concurrent.atomic.AtomicBoolean WARMUP_STARTED =
            new java.util.concurrent.atomic.AtomicBoolean();
    private static volatile boolean warmedUp;

    // Set by the mixin wiring while the calling thread holds the generator
    // genLock. Under that lock no other caller can reach the collector, so a
    // lone request can never grow past K=1: waiting out the accumulation
    // window and then dispatching at K=1 (2.442 ms vs vanilla 1.710 ms/chunk,
    // q-superchunk-port-0012 fixed point) is pure loss. q-superchunk-port-0073
    // bypasses straight to vanilla CPU in that shape.
    private static final ThreadLocal<Boolean> GEN_LOCK_HELD = new ThreadLocal<>();

    public static void setGenLockHeld(boolean held) {
        if (held) GEN_LOCK_HELD.set(Boolean.TRUE);
        else GEN_LOCK_HELD.remove();
    }

    static boolean genLockHeld() {
        return Boolean.TRUE.equals(GEN_LOCK_HELD.get());
    }

    /** K=1 bypass decision: dispatch only at/above the efficient batch size. */
    static boolean shouldBypassK1(int pendingSize) {
        return pendingSize < GpuTerrainBatcher.MIN_EFFICIENT_BATCH_CHUNKS;
    }
    private static final ArrayDeque<Pending> pending = new ArrayDeque<>();
    private static long firstQueuedNanos;

    // Batch prefetch session store (design SUPERCHUNK-BATCHDESIGN-0035 §1.1-1.2):
    // batchPrefetchTerrain writes one entry per position and the matching
    // generateChunk -> tryGenerate call consumes it at the head of the next
    // visit. Entries are only ever written and consumed while the caller
    // holds the generator genLock (the mixin wiring owns that), so no other
    // thread can observe, steal or double-consume them; closeLocked and
    // clearPrecomputed drop any leftovers from an aborted session.
    private static final Map<Long, Precomputed> precomputed = new HashMap<>();

    // Worker clones of the canonical generator, registered by
    // ParallelOverworldGenerator (q-superchunk-port-0306). A prefetch entry
    // stored under the canonical generator may be consumed by one of its
    // registered worker clones: clones are constructed from the same world
    // and seed, so their noise fields are deterministic duplicates of the
    // canonical generator's, and the entry's heightMap slice is written into
    // the clone's own heightMap field. Identity map: generators must be
    // matched by reference, never by equals.
    private static final Map<ChunkGeneratorOverworld, ChunkGeneratorOverworld> workerToCanonical =
            new java.util.IdentityHashMap<>();

    /** Registers {@code worker} as a parallel-generation clone of {@code canonical}. */
    public static void registerWorkerGenerator(ChunkGeneratorOverworld canonical,
                                               ChunkGeneratorOverworld worker) {
        if (canonical == null || worker == null || canonical == worker) {
            return;
        }
        synchronized (BATCH_LOCK) {
            workerToCanonical.put(worker, canonical);
        }
    }

    private static boolean isConsumerFor(ChunkGeneratorOverworld entryGenerator,
                                         ChunkGeneratorOverworld consumer) {
        return entryGenerator == consumer || workerToCanonical.get(consumer) == entryGenerator;
    }

    /** Resolves a registered worker clone to its canonical generator. Caller holds BATCH_LOCK. */
    private static ChunkGeneratorOverworld canonicalOfLocked(ChunkGeneratorOverworld generator) {
        ChunkGeneratorOverworld canonical = workerToCanonical.get(generator);
        return canonical != null ? canonical : generator;
    }

    private static final class Precomputed {
        final ChunkGeneratorOverworld generator;
        final double[] heightMap;
        final char[] primer;

        Precomputed(ChunkGeneratorOverworld generator, double[] heightMap, char[] primer) {
            this.generator = generator;
            this.heightMap = heightMap;
            this.primer = primer;
        }
    }

    static long chunkKey(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFF_FFFFL);
    }

    private static final class Pending {
        final int x;
        final int z;
        final char[] data;
        final double[] heightMap;
        final float[] baseHeights;
        final float[] variations;
        final char stoneId;
        final char oceanId;
        boolean done;
        boolean success;

        Pending(int x, int z, char[] data, double[] heightMap, float[] baseHeights,
                float[] variations, char stoneId, char oceanId) {
            this.x = x;
            this.z = z;
            this.data = data;
            this.heightMap = heightMap;
            this.baseHeights = baseHeights;
            this.variations = variations;
            this.stoneId = stoneId;
            this.oceanId = oceanId;
        }
    }

    private OverworldGpuTerrain() {
    }

    public static boolean tryGenerate(ChunkGeneratorOverworld generator, int x, int z, ChunkPrimer primer) {
        // Precomputed consumption comes first (design §1.1 phase C): a batch
        // prefetch session already paid for this chunk, so apply its slices
        // instead of re-dispatching through the micro-batch collector.
        if (primer != null && primer.getClass() == ChunkPrimer.class
                && consumePrecomputed(generator, x, z, primer)) {
            return true;
        }
        if (!SuperChunkMod.config().gpuConfig().enabled() || !VkComputeBackend.isAvailable()
                || !VkComputeBackend.isFp64() || generator.getClass() != ChunkGeneratorOverworld.class
                || primer.getClass() != ChunkPrimer.class) {
            return false;
        }
        return generate(generator, x, z, primer);
    }

    /**
     * Applies and removes the precomputed slices for (x, z), if a batch
     * prefetch session stored them for this exact generator. The heightMap
     * slice replaces the generator's shared heightMap contents (vanilla's
     * interpolation step, the only reader, is cancelled by the mixin) and
     * the primer slice goes through the same applyPrimer as a live batch.
     */
    private static boolean consumePrecomputed(ChunkGeneratorOverworld generator, int x, int z, ChunkPrimer primer) {
        synchronized (BATCH_LOCK) {
            // Peek first (q-superchunk-port-0306): a mismatched consumer must
            // not destroy the entry — with parallel generation enabled under
            // gpu.enabled, the canonical generator and its worker clones all
            // reach this point, and the old remove-then-check dropped the
            // entry for whichever thread arrived second.
            Precomputed pre = precomputed.get(chunkKey(x, z));
            if (pre == null || !isConsumerFor(pre.generator, generator)) return false;
            precomputed.remove(chunkKey(x, z));
            char[] data = FastChunkBuilder.primerData(primer);
            if (data == null) return false;
            try {
                double[] heightMap = (double[]) Fields.HEIGHT_MAP.get(generator);
                System.arraycopy(pre.heightMap, 0, heightMap, 0,
                        Math.min(HEIGHTMAP_SIZE, heightMap.length));
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                return false;
            }
            applyPrimer(pre.primer, data);
            return true;
        }
    }

    /** Drops every unconsumed precomputed entry (aborted batch session). */
    public static void clearPrecomputed() {
        synchronized (BATCH_LOCK) {
            precomputed.clear();
        }
    }

    /** Returns true if a batch prefetch entry is already cached for (x, z). */
    public static boolean hasPrecomputed(int x, int z) {
        synchronized (BATCH_LOCK) {
            return precomputed.containsKey(chunkKey(x, z));
        }
    }

    static int precomputedSize() {
        synchronized (BATCH_LOCK) {
            return precomputed.size();
        }
    }

    private static boolean generate(ChunkGeneratorOverworld generator, int x, int z, ChunkPrimer primer) {
        Pending request;
        synchronized (BATCH_LOCK) {
            if (disabled || !VkComputeBackend.isAvailable()) return false;
            if (genLockHeld() && pending.isEmpty()) {
                // Nobody can join under genLock: this would be a K=1 dispatch
                // after a full window wait. Vanilla CPU wins; skip both.
                long count = SuperChunkDiag.K1_BYPASS_IMMEDIATE.incrementAndGet();
                if (SuperChunkDiag.ENABLED) {
                    SuperChunkDiag.LOGGER.info("k1bypass kind=immediate count={} thread={}",
                            count, Thread.currentThread().getName());
                }
                return false;
            }

            try {
                if (!ensureBatcherLocked(generator)) return false;

                char[] data = FastChunkBuilder.primerData(primer);
                if (data == null) return false;
                Biome[] biomes = (Biome[]) Fields.BIOMES.get(generator);
                float[] baseHeights = new float[BIOME_GRID_SIZE];
                float[] variations = new float[BIOME_GRID_SIZE];
                extractBiomeHeights(biomes, baseHeights, variations);

                IBlockState ocean = (IBlockState) Fields.OCEAN.get(generator);
                int stoneId = Block.BLOCK_STATE_IDS.get(Blocks.STONE.getDefaultState());
                int oceanId = Block.BLOCK_STATE_IDS.get(ocean);
                if (stoneId <= 0 || stoneId > Character.MAX_VALUE || oceanId <= 0 || oceanId > Character.MAX_VALUE) {
                    return false;
                }
                double[] heightMap = (double[]) Fields.HEIGHT_MAP.get(generator);
                request = new Pending(x, z, data, heightMap, baseHeights, variations,
                        (char) stoneId, (char) oceanId);
                if (pending.isEmpty()) firstQueuedNanos = System.nanoTime();
                pending.add(request);

                GpuConfig gpu = SuperChunkMod.config().gpuConfig();
                int limit = Math.max(GpuTerrainBatcher.MIN_EFFICIENT_BATCH_CHUNKS,
                        Math.min(gpu.batchLimit(), 128));
                long deadline = firstQueuedNanos + Math.max(0, gpu.batchWindowMicros()) * 1_000L;
                if (pending.size() >= limit || (genLockHeld() && !shouldBypassK1(pending.size()))) {
                    // Under genLock no further caller can join, so a batch that
                    // already reached K>=2 flushes now instead of at expiry.
                    flushLocked();
                }
                if (!request.done) {
                    // Wait out the accumulation window; the last waiter (or a
                    // later caller filling the batch) dispatches for everyone.
                    // On expiry with K<2 flushLocked bypasses to vanilla CPU
                    // (q-0073): returning success=false keeps the synchronous
                    // primer contract, vanilla just generates it instead.
                    // With the async pipeline armed, the flush only submits:
                    // the pump inside awaitRequestLocked completes the
                    // readback here, at first use, before this call returns.
                    awaitRequestLocked(request, deadline);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                closeLocked();
                disabled = true;
                VkComputeBackend.LOGGER.warn("Overworld GPU integration disabled for this server", e);
                return false;
            }
        }
        return request.success;
    }

    /**
     * Makes the batcher ready for {@code generator} (canonicalised when
     * {@code generator} is a registered parallel worker clone, q-0313),
     * switching generators only when the canonical owner actually changes.
     * Caller holds BATCH_LOCK. Queued chunks are never carried across a
     * generator switch: they are flushed with the old batcher before it is
     * closed. Returns true only when a GPU-ready batcher is in place.
     */
    private static boolean ensureBatcherLocked(ChunkGeneratorOverworld generator) throws IllegalAccessException {
        ChunkGeneratorOverworld canonical = canonicalOfLocked(generator);
        NoiseGeneratorOctaves depth = (NoiseGeneratorOctaves) Fields.DEPTH.get(canonical);
        if (owner != canonical || depthSource != depth) {
            flushLocked();
            closeLocked();
            world = (World) Fields.WORLD.get(canonical);
            owner = canonical;
            depthSource = depth;
            batcher = createBatcher(canonical, depth);
        }
        return batcher != null && batcher.isGpuReady();
    }

    /** Extracts the generateBatch biome inputs from a filled 10x10 biome grid. */
    static void extractBiomeHeights(Biome[] biomes, float[] baseHeights, float[] variations) {
        for (int i = 0; i < BIOME_GRID_SIZE; i++) {
            baseHeights[i] = biomes[i].getBaseHeight();
            variations[i] = biomes[i].getHeightVariation();
        }
    }

    /**
     * Phase A capture (design §1.1): re-runs vanilla's deterministic biome
     * grid query into a private array — the same call setBlocksInChunk makes
     * into the generator's shared field (x*4-2, z*4-2, 10x10) — and extracts
     * the baseHeights/variations pair from it. Returns {baseHeights, variations}.
     */
    static float[][] captureBiomeGrid(BiomeProvider provider, int x, int z) {
        Biome[] biomes = provider.getBiomesForGeneration(
                new Biome[BIOME_GRID_SIZE], x * 4 - 2, z * 4 - 2, 10, 10);
        float[] baseHeights = new float[BIOME_GRID_SIZE];
        float[] variations = new float[BIOME_GRID_SIZE];
        extractBiomeHeights(biomes, baseHeights, variations);
        return new float[][]{baseHeights, variations};
    }

    /**
     * q-superchunk-port-0315: one dummy batch dispatch on a daemon thread,
     * started at world load, so the first real batch does not pay SPIR-V
     * pipeline creation (~190ms measured, lane sc-populate0314 §2) inside
     * the measured prep phase. The dummy result is discarded — nothing is
     * stored into the precomputed map. Runs at most once per JVM; failures
     * fold to a log line and leave the normal first-batch path untouched.
     */
    public static void warmupAsync(ChunkGeneratorOverworld generator) {
        if (generator == null || generator.getClass() != ChunkGeneratorOverworld.class
                || !SuperChunkMod.config().gpuConfig().enabled()
                || !WARMUP_STARTED.compareAndSet(false, true)) {
            return;
        }
        Thread t = new Thread(() -> {
            synchronized (BATCH_LOCK) {
                if (disabled || !VkComputeBackend.isAvailable() || !VkComputeBackend.isFp64()) return;
                try {
                    if (!ensureBatcherLocked(generator)) return;
                    int stoneId = Block.BLOCK_STATE_IDS.get(Blocks.STONE.getDefaultState());
                    IBlockState ocean = (IBlockState) Fields.OCEAN.get(generator);
                    int oceanId = Block.BLOCK_STATE_IDS.get(ocean);
                    if (stoneId <= 0 || stoneId > Character.MAX_VALUE
                            || oceanId <= 0 || oceanId > Character.MAX_VALUE) {
                        return;
                    }
                    int n = GpuTerrainBatcher.MIN_EFFICIENT_BATCH_CHUNKS;
                    int[] coords = new int[n * 2];
                    float[] baseHeights = new float[n * BIOME_GRID_SIZE];
                    float[] variations = new float[n * BIOME_GRID_SIZE];
                    GpuTerrainBatcher.BatchResult res = dispatchLocked(
                            coords, baseHeights, variations, (char) stoneId, (char) oceanId);
                    warmedUp = res != null;
                    VkComputeBackend.LOGGER.info("Overworld GPU warmup dispatch done (usedGpu={})",
                            res != null && res.usedGpu());
                } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
                    VkComputeBackend.LOGGER.warn("Overworld GPU warmup failed; first batch pays pipeline cost", e);
                }
            }
        }, "SuperChunk-GpuWarmup");
        t.setDaemon(true);
        t.start();
    }

    /**
     * Batch prefetch session (design §1.1 A+B): captures the biome grid for
     * every position, dispatches ONE generateBatch for all of them and stores
     * the per-position slices as precomputed entries for tryGenerate to
     * consume when the caller walks the positions through generateChunk
     * (phase C, owned by the mixin wiring under the same genLock hold).
     * Returns false — storing nothing — when any prerequisite fails, so the
     * caller falls back to the existing per-position path for every position.
     * Caller must hold the generator genLock (not BATCH_LOCK).
     */
    public static boolean batchPrefetchTerrain(ChunkGeneratorOverworld generator, List<int[]> positions) {
        if (positions == null || positions.size() < GpuTerrainBatcher.MIN_EFFICIENT_BATCH_CHUNKS
                || generator.getClass() != ChunkGeneratorOverworld.class
                || !SuperChunkMod.config().gpuConfig().enabled()
                || !VkComputeBackend.isFp64()) {
            return false;
        }
        // q-superchunk-port-0315 Phase A parallelisation: captureBiomeGrid is
        // a pure read against the biome provider. BiomeProviderThreadLocalMixin
        // gives off-thread callers a private GenLayer/BiomeCache stack, but
        // ONLY for the exact BiomeProvider class — subclasses keep the serial
        // in-lock capture below (thread-safety verdict recorded in lane
        // sc-populate0315 RESULT §2). Capture runs BEFORE BATCH_LOCK so the
        // lock only covers dispatch + store.
        final int preN = Math.min(positions.size(), Math.max(
                GpuTerrainBatcher.MIN_EFFICIENT_BATCH_CHUNKS,
                Math.min(SuperChunkMod.config().gpuConfig().batchLimit(), 128)));
        final BiomeProvider preProvider = world != null ? world.getBiomeProvider() : null;
        final boolean parallelA = preProvider != null
                && preProvider.getClass() == BiomeProvider.class && preN >= 32;
        final int[] preCoords = parallelA ? new int[preN * 2] : null;
        final float[] preBase = parallelA ? new float[preN * BIOME_GRID_SIZE] : null;
        final float[] preVar = parallelA ? new float[preN * BIOME_GRID_SIZE] : null;
        long preCaptureNanos = 0L;
        if (parallelA) {
            long t0 = System.nanoTime();
            java.util.stream.IntStream.range(0, preN).parallel().forEach(c -> {
                int[] pos = positions.get(c);
                preCoords[c * 2] = pos[0];
                preCoords[c * 2 + 1] = pos[1];
                float[][] captured = captureBiomeGrid(preProvider, pos[0], pos[1]);
                System.arraycopy(captured[0], 0, preBase, c * BIOME_GRID_SIZE, BIOME_GRID_SIZE);
                System.arraycopy(captured[1], 0, preVar, c * BIOME_GRID_SIZE, BIOME_GRID_SIZE);
            });
            preCaptureNanos = System.nanoTime() - t0;
        }
        synchronized (BATCH_LOCK) {
            if (disabled || !VkComputeBackend.isAvailable()) return false;
            try {
                if (!ensureBatcherLocked(generator)) return false;

                GpuConfig gpu = SuperChunkMod.config().gpuConfig();
                int limit = Math.max(GpuTerrainBatcher.MIN_EFFICIENT_BATCH_CHUNKS,
                        Math.min(gpu.batchLimit(), 128));
                int n = Math.min(positions.size(), limit);

                int stoneId = Block.BLOCK_STATE_IDS.get(Blocks.STONE.getDefaultState());
                IBlockState ocean = (IBlockState) Fields.OCEAN.get(generator);
                int oceanId = Block.BLOCK_STATE_IDS.get(ocean);
                if (stoneId <= 0 || stoneId > Character.MAX_VALUE
                        || oceanId <= 0 || oceanId > Character.MAX_VALUE) {
                    return false;
                }

                long phaseAStart = System.nanoTime();
                BiomeProvider provider = world.getBiomeProvider();
                int[] coords = new int[n * 2];
                float[] baseHeights = new float[n * BIOME_GRID_SIZE];
                float[] variations = new float[n * BIOME_GRID_SIZE];
                if (parallelA && n == preN && provider == preProvider) {
                    // Pre-captured outside BATCH_LOCK (see above). A_us in the
                    // batchphases diag still reports the true capture cost.
                    System.arraycopy(preCoords, 0, coords, 0, coords.length);
                    System.arraycopy(preBase, 0, baseHeights, 0, baseHeights.length);
                    System.arraycopy(preVar, 0, variations, 0, variations.length);
                    phaseAStart = System.nanoTime() - preCaptureNanos;
                } else {
                    for (int c = 0; c < n; c++) {
                        int[] pos = positions.get(c);
                        coords[c * 2] = pos[0];
                        coords[c * 2 + 1] = pos[1];
                        float[][] captured = captureBiomeGrid(provider, pos[0], pos[1]);
                        System.arraycopy(captured[0], 0, baseHeights, c * BIOME_GRID_SIZE, BIOME_GRID_SIZE);
                        System.arraycopy(captured[1], 0, variations, c * BIOME_GRID_SIZE, BIOME_GRID_SIZE);
                    }
                }

                long phaseBStart = System.nanoTime();
                GpuTerrainBatcher.BatchResult result =
                        dispatchLocked(coords, baseHeights, variations, (char) stoneId, (char) oceanId);
                long storeStart = System.nanoTime();
                if (result == null) return false;

                ChunkGeneratorOverworld canonical = canonicalOfLocked(generator);
                for (int c = 0; c < n; c++) {
                    int[] pos = positions.get(c);
                    double[] heightMap = Arrays.copyOfRange(result.heightMaps(),
                            c * HEIGHTMAP_SIZE, (c + 1) * HEIGHTMAP_SIZE);
                    char[] primerSlice = Arrays.copyOfRange(result.primers(),
                            c * PRIMER_SIZE, (c + 1) * PRIMER_SIZE);
                    precomputed.put(chunkKey(pos[0], pos[1]),
                            new Precomputed(canonical, heightMap, primerSlice));
                }
                if (SuperChunkDiag.ENABLED) {
                    SuperChunkDiag.LOGGER.info("batchphases K={} A_us={} B_us={} store_us={} usedGpu={} thread={}",
                            n, (phaseBStart - phaseAStart) / 1_000L,
                            (storeStart - phaseBStart) / 1_000L,
                            SuperChunkDiag.usSince(storeStart),
                            result.usedGpu(),
                            Thread.currentThread().getName());
                }
                if (result.usedGpu() && !dispatched) {
                    dispatched = true;
                    VkComputeBackend.LOGGER.info(
                            "Overworld fp64 Vulkan terrain generation active (batch prefetch, {} chunks, device={})",
                            n, VkComputeBackend.deviceName());
                }
                return true;
            } catch (ReflectiveOperationException | LinkageError e) {
                closeLocked();
                disabled = true;
                VkComputeBackend.LOGGER.warn("Overworld GPU batch prefetch disabled for this server", e);
                return false;
            } catch (RuntimeException e) {
                VkComputeBackend.LOGGER.warn("Overworld GPU batch prefetch failed; falling back per-position", e);
                return false;
            }
        }
    }

    /** One generateBatch call with failure folded to null. Caller holds BATCH_LOCK. */
    private static GpuTerrainBatcher.BatchResult dispatchLocked(int[] coords, float[] baseHeights,
            float[] variations, char stoneId, char oceanId) {
        try {
            GpuTerrainBatcher.BatchResult res =
                    batcher.generateBatch(coords, baseHeights, variations, stoneId, oceanId);
            VkComputeBackend.LOGGER.info("Overworld GPU batch dispatch K={} usedGpu={} elapsedMs={}",
                    coords.length / 2, res.usedGpu(),
                    String.format(java.util.Locale.ROOT, "%.2f", res.elapsedNanos() / 1_000_000.0));
            return res;
        } catch (LinkageError e) {
            disabled = true;
            if (batcher != null) batcher.close();
            VkComputeBackend.LOGGER.warn(
                    "Overworld GPU disabled for this server after fatal LinkageError ({} chunks)",
                    coords.length / 2, e);
            return null;
        } catch (RuntimeException e) {
            VkComputeBackend.LOGGER.warn("Overworld GPU batch dispatch failed ({} chunks)",
                    coords.length / 2, e);
            return null;
        }
    }

    /** One submit into a pipeline slot with failure folded to null. Caller holds BATCH_LOCK. */
    private static GpuTerrainBatcher.PendingGpuBatch submitLocked(int[] coords, float[] baseHeights,
            float[] variations, char stoneId, char oceanId) {
        try {
            return batcher.trySubmitGpuBatch(coords, baseHeights, variations, stoneId, oceanId);
        } catch (LinkageError e) {
            disabled = true;
            if (batcher != null) batcher.close();
            VkComputeBackend.LOGGER.warn(
                    "Overworld GPU disabled for this server after fatal LinkageError on submit ({} chunks)",
                    coords.length / 2, e);
            return null;
        } catch (RuntimeException e) {
            VkComputeBackend.LOGGER.warn("Overworld GPU batch submit failed ({} chunks)",
                    coords.length / 2, e);
            return null;
        }
    }

    /** A batch submitted into a pipeline slot, with the requests it serves. */
    private static final class InFlight {
        final GpuTerrainBatcher.PendingGpuBatch batch;
        final List<Pending> requests;

        InFlight(GpuTerrainBatcher.PendingGpuBatch batch, List<Pending> requests) {
            this.batch = batch;
            this.requests = requests;
        }
    }

    private static final ArrayDeque<InFlight> inFlight = new ArrayDeque<>();

    /** Flattens a request list into generateBatch-shaped arrays. */
    private record BatchArrays(int[] coords, float[] baseHeights, float[] variations) {
    }

    private static BatchArrays buildArrays(List<Pending> batch) {
        int n = batch.size();
        int[] coords = new int[n * 2];
        float[] baseHeights = new float[n * BIOME_GRID_SIZE];
        float[] variations = new float[n * BIOME_GRID_SIZE];
        for (int c = 0; c < n; c++) {
            Pending p = batch.get(c);
            coords[c * 2] = p.x;
            coords[c * 2 + 1] = p.z;
            System.arraycopy(p.baseHeights, 0, baseHeights, c * BIOME_GRID_SIZE, BIOME_GRID_SIZE);
            System.arraycopy(p.variations, 0, variations, c * BIOME_GRID_SIZE, BIOME_GRID_SIZE);
        }
        return new BatchArrays(coords, baseHeights, variations);
    }

    /** Applies a finished batch result to its requests and wakes the waiters. Caller holds BATCH_LOCK. */
    private static void distributeLocked(GpuTerrainBatcher.BatchResult result, List<Pending> batch) {
        int n = batch.size();
        for (int c = 0; c < n; c++) {
            Pending p = batch.get(c);
            if (result != null) {
                int hm = Math.min(HEIGHTMAP_SIZE, p.heightMap.length);
                System.arraycopy(result.heightMaps(), c * HEIGHTMAP_SIZE, p.heightMap, 0, hm);
                applyPrimer(Arrays.copyOfRange(result.primers(),
                        c * PRIMER_SIZE, (c + 1) * PRIMER_SIZE), p.data);
                p.success = true;
            }
            p.done = true;
        }
        if (result != null && result.usedGpu() && !dispatched) {
            dispatched = true;
            VkComputeBackend.LOGGER.info(
                    "Overworld fp64 Vulkan terrain generation active (batched, {} chunks, device={})",
                    n, VkComputeBackend.deviceName());
        }
        BATCH_LOCK.notifyAll();
    }

    /**
     * Completes the oldest in-flight batch (blocking on its fence) and
     * distributes its results. On readback failure the batch is
     * regenerated through the synchronous path, which degrades to the
     * CPU reference — the same failure folding as a sync dispatch.
     * Caller holds BATCH_LOCK.
     */
    private static void completeOldestInFlightLocked() {
        InFlight head = inFlight.pollFirst();
        if (head == null) {
            return;
        }
        GpuTerrainBatcher.BatchResult result = null;
        try {
            result = batcher.completeGpuBatch(head.batch);
        } catch (LinkageError e) {
            disabled = true;
            if (batcher != null) batcher.close();
            VkComputeBackend.LOGGER.warn(
                    "Overworld GPU disabled for this server after fatal LinkageError on completion ({} chunks)",
                    head.requests.size(), e);
        } catch (RuntimeException e) {
            VkComputeBackend.LOGGER.warn("Overworld GPU batch completion failed ({} chunks)",
                    head.requests.size(), e);
        }
        if (result == null && batcher != null && !disabled) {
            BatchArrays arrays = buildArrays(head.requests);
            result = dispatchLocked(arrays.coords(), arrays.baseHeights(), arrays.variations(),
                    head.requests.get(0).stoneId, head.requests.get(0).oceanId);
        }
        distributeLocked(result, head.requests);
    }

    /**
     * Waits until {@code request} is settled: flushes the queue at the
     * deadline, and pumps the async pipeline while any batch is in
     * flight. The pump never returns while the caller's own request is
     * inside an in-flight batch — generate() must not report
     * success=false (vanilla regenerates into the same primer) while a
     * GPU completion could still write into it. Caller holds BATCH_LOCK.
     */
    private static void awaitRequestLocked(Pending request, long deadlineNanos) throws InterruptedException {
        while (!request.done) {
            if (!inFlight.isEmpty()) {
                InFlight head = inFlight.peekFirst();
                if (head.batch.isComplete() || System.nanoTime() > deadlineNanos) {
                    completeOldestInFlightLocked();
                } else {
                    BATCH_LOCK.wait(1L);
                }
                continue;
            }
            if (pending.isEmpty()) {
                // Defensive: the request is neither queued, in flight nor
                // done. Fail it rather than spin.
                request.done = true;
                request.success = false;
                return;
            }
            long remaining = deadlineNanos - System.nanoTime();
            if (remaining <= 0) {
                flushLocked();
            } else {
                BATCH_LOCK.wait(remaining / 1_000_000L, (int) (remaining % 1_000_000L));
            }
        }
    }

    /** Dispatches every queued chunk as one generateBatch. Caller holds BATCH_LOCK. */
    private static void flushLocked() {
        if (shouldBypassK1(pending.size())) {
            // K=1 (or empty) at flush time: vanilla CPU generates instead of a
            // K=1 GPU dispatch (q-0073). Covers window expiry and generator
            // switch; the genLock immediate path never reaches the queue.
            if (!pending.isEmpty()) {
                long count = SuperChunkDiag.K1_BYPASS_WINDOW.incrementAndGet();
                if (SuperChunkDiag.ENABLED) {
                    SuperChunkDiag.LOGGER.info("k1bypass kind=window count={} thread={}",
                            count, Thread.currentThread().getName());
                }
            }
            failPendingLocked();
            return;
        }
        if (batcher == null) {
            failPendingLocked();
            return;
        }
        List<Pending> batch = new ArrayList<>(pending);
        pending.clear();
        BatchArrays arrays = buildArrays(batch);
        char stoneId = batch.get(0).stoneId;
        char oceanId = batch.get(0).oceanId;

        if (batcher.asyncPipelineArmed()) {
            // Async pipeline (q-superchunk-port-0281): submit into a free
            // slot and let the waiters complete the readback at first use
            // (see the pump in generate()). The in-flight count is bounded
            // by the pipeline depth: at the bound the oldest batch is
            // completed here before another slot is taken.
            GpuTerrainBatcher.PendingGpuBatch submitted =
                    submitLocked(arrays.coords(), arrays.baseHeights(), arrays.variations(),
                            stoneId, oceanId);
            if (submitted != null) {
                inFlight.addLast(new InFlight(submitted, batch));
                int depth = Math.max(1, SuperChunkMod.config().gpuConfig().batchPipelineDepth());
                while (inFlight.size() >= depth) {
                    completeOldestInFlightLocked();
                }
                return;
            }
            // Submit failed: fall through to the synchronous dispatch,
            // which degrades to the CPU reference inside the batcher.
        }

        long queueWaitUs = SuperChunkDiag.usSince(firstQueuedNanos);
        long phaseBStart = System.nanoTime();
        GpuTerrainBatcher.BatchResult result = dispatchLocked(arrays.coords(),
                arrays.baseHeights(), arrays.variations(), stoneId, oceanId);
        if (SuperChunkDiag.ENABLED) {
            SuperChunkDiag.LOGGER.info("collector K={} queueWait_us={} B_us={} thread={}",
                    batch.size(), queueWaitUs, SuperChunkDiag.usSince(phaseBStart),
                    Thread.currentThread().getName());
        }
        distributeLocked(result, batch);
    }

    private static void failPendingLocked() {
        for (Pending p : pending) {
            p.done = true;
            p.success = false;
        }
        pending.clear();
        BATCH_LOCK.notifyAll();
    }

    // Vanilla only writes stone and ocean. Keep any existing primer data in air positions.
    static void applyPrimer(char[] generated, char[] destination) {
        for (int i = 0; i < destination.length; i++) {
            if (generated[i] != 0) destination[i] = generated[i];
        }
    }

    private static GpuTerrainBatcher createBatcher(ChunkGeneratorOverworld generator, NoiseGeneratorOctaves depth)
            throws IllegalAccessException {
        ChunkGeneratorSettings s = (ChunkGeneratorSettings) Fields.SETTINGS.get(generator);
        if (s == null) return null;
        Settings settings = new Settings(s.coordinateScale, s.heightScale, s.upperLimitScale, s.lowerLimitScale,
                s.depthNoiseScaleX, s.depthNoiseScaleZ, s.mainNoiseScaleX, s.mainNoiseScaleY, s.mainNoiseScaleZ,
                s.baseSize, s.stretchY, s.biomeDepthWeight, s.biomeDepthOffSet, s.biomeScaleWeight, s.biomeScaleOffset,
                s.seaLevel, Fields.TERRAIN_TYPE.get(generator) == WorldType.AMPLIFIED);

        // Snapshot the actual noise sources after Forge's InitNoiseGensEvent.
        // A modded subclass can implement a different algorithm, so it stays on the CPU.
        OctaveTables tables = captureTables(
                (NoiseGeneratorOctaves) Fields.MIN.get(generator), (NoiseGeneratorOctaves) Fields.MAX.get(generator),
                (NoiseGeneratorOctaves) Fields.MAIN.get(generator), depth);
        return tables == null ? null : new GpuTerrainBatcher(tables, settings);
    }

    static OctaveTables captureTables(NoiseGeneratorOctaves min, NoiseGeneratorOctaves max,
                                     NoiseGeneratorOctaves main, NoiseGeneratorOctaves depth) throws IllegalAccessException {
        byte[] perms = new byte[TOTAL_OCTAVES * 256];
        double[] coords = new double[TOTAL_OCTAVES * 3];
        NoiseGeneratorOctaves[] sources = {min, max, main, depth};
        int[] counts = {16, 16, 8, 16};
        int slot = 0;
        for (int i = 0; i < sources.length; i++) {
            NoiseGeneratorOctaves source = sources[i];
            if (source == null || source.getClass() != NoiseGeneratorOctaves.class) return null;
            NoiseGeneratorImproved[] octaves = (NoiseGeneratorImproved[]) Fields.OCTAVES.get(source);
            if (octaves.length != counts[i]) return null;
            for (NoiseGeneratorImproved octave : octaves) {
                if (octave == null || octave.getClass() != NoiseGeneratorImproved.class) return null;
                int[] permutation = (int[]) Fields.PERMUTATIONS.get(octave);
                for (int j = 0; j < 256; j++) {
                    perms[slot * 256 + j] = (byte) permutation[j];
                }
                coords[slot * 3] = octave.xCoord;
                coords[slot * 3 + 1] = octave.yCoord;
                coords[slot * 3 + 2] = octave.zCoord;
                slot++;
            }
        }
        return new OctaveTables(perms, coords);
    }

    public static void unload(World unloaded) {
        synchronized (BATCH_LOCK) {
            if (world == unloaded) closeLocked();
        }
    }

    public static void shutdown() {
        synchronized (BATCH_LOCK) {
            closeLocked();
            workerToCanonical.clear();
            disabled = false;
            warmedUp = false;
            WARMUP_STARTED.set(false);
        }
    }

    /**
     * Production caller for the two DETACHED Vulkan kernels that have no
     * hot-path batch point (audit §6-31 MinableRunsVk, §6-32
     * Mc1122NoiseParity): runs both parity checks against their CPU
     * references on the live device and returns human-readable result
     * lines. Runs under BATCH_LOCK with the async pipeline drained
     * first, so the diagnostic never interleaves with collector batches
     * on the shared slot buffers. Backs {@code /sc gpu parity}.
     */
    public static List<String> runParityDiagnostic(long seed, int chunkCount) {
        synchronized (BATCH_LOCK) {
            while (!inFlight.isEmpty()) {
                completeOldestInFlightLocked();
            }
            List<String> lines = new ArrayList<>();
            if (!VkComputeBackend.isAvailable() || !VkComputeBackend.isFp64()) {
                lines.add("gpu parity: unavailable (no shaderFloat64 Vulkan device)");
                return lines;
            }
            Mc1122NoiseParity.ParityReport report = Mc1122NoiseParity.verifyVulkan(
                    seed, chunkCount, Settings.vanillaDefault());
            lines.add(report == null
                    ? "gpu parity terrain: unavailable"
                    : "gpu parity terrain: " + report.summary() + " bitExact=" + report.isBitExact());

            int n = 1024;
            double[] s = new double[n];
            double[] c = new double[n];
            double[] r = new double[n];
            int[] min = new int[n];
            int[] max = new int[n];
            java.util.Random rand = new java.util.Random(0x5EED_1212L);
            for (int i = 0; i < n; i++) {
                s[i] = rand.nextDouble();
                c[i] = -20.0 + rand.nextDouble() * 340.0;
                r[i] = 0.05 + rand.nextDouble() * 24.0;
                min[i] = (int) Math.floor(c[i] - r[i]) - 2;
                max[i] = (int) Math.ceil(c[i] + r[i]) + 2;
            }
            long[] gpu = MinableRunsVk.computeRuns(s, c, r, min, max);
            long mismatches = 0;
            for (int i = 0; i < n; i++) {
                if (dev.superchunk.worldgen.MinableRuns.run(s[i], c[i], r[i], min[i], max[i]) != gpu[i]) {
                    mismatches++;
                }
            }
            lines.add("gpu parity minableRuns: cases=" + n + " mismatches=" + mismatches);
            return lines;
        }
    }

    /** Caller holds BATCH_LOCK. Queued callers fail so vanilla CPU generation proceeds. */
    private static void closeLocked() {
        // Drain the async pipeline first: its completions distribute into
        // the in-flight requests (and may fall back through the batcher),
        // so they must run before the batcher is closed.
        while (!inFlight.isEmpty()) {
            completeOldestInFlightLocked();
        }
        failPendingLocked();
        precomputed.clear();
        if (owner != null) {
            ChunkGeneratorOverworld prevOwner = owner;
            workerToCanonical.values().removeIf(c -> c == prevOwner);
        }
        if (batcher != null) batcher.close();
        batcher = null;
        owner = null;
        depthSource = null;
        dispatched = false;
        world = null;
    }

    private static final class Fields {
        private static final Field WORLD = overworld("world", "field_185995_n");
        private static final Field BIOMES = overworld("biomesForGeneration", "field_185981_C");
        private static final Field SETTINGS = overworld("settings", "field_186000_s");
        private static final Field TERRAIN_TYPE = overworld("terrainType", "field_185997_p");
        private static final Field HEIGHT_MAP = overworld("heightMap", "field_185998_q");
        private static final Field OCEAN = overworld("oceanBlock", "field_186001_t");
        private static final Field MIN = overworld("minLimitPerlinNoise", "field_185991_j");
        private static final Field MAX = overworld("maxLimitPerlinNoise", "field_185992_k");
        private static final Field MAIN = overworld("mainPerlinNoise", "field_185993_l");
        private static final Field DEPTH = overworld("depthNoise", "field_185984_c");
        private static final Field OCTAVES = findField(
                NoiseGeneratorOctaves.class, "generatorCollection", "field_76307_a");
        private static final Field PERMUTATIONS = findField(
                NoiseGeneratorImproved.class, "permutations", "field_76312_d");

        private static Field overworld(String mcp, String srg) {
            return findField(ChunkGeneratorOverworld.class, mcp, srg);
        }

        private static Field findField(Class<?> type, String mcp, String srg) {
            try {
                Field field;
                try {
                    field = type.getDeclaredField(mcp);
                } catch (NoSuchFieldException missingMcp) {
                    field = type.getDeclaredField(srg);
                }
                field.setAccessible(true);
                return field;
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Missing terrain field " + type.getName() + "." + mcp, e);
            }
        }
    }
}
