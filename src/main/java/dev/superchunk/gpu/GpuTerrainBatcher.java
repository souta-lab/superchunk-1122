package dev.superchunk.gpu;

import dev.superchunk.gpu.Mc1122OverworldParams.OctaveTables;
import dev.superchunk.gpu.Mc1122OverworldParams.Settings;
import org.apache.logging.log4j.Logger;

/**
 * K-chunk Vulkan compute batch dispatcher for Minecraft 1.12.2 Overworld terrain generation
 * ({@code generateHeightmap} + {@code setBlocksInChunk}).
 *
 * <p>Delegates the device work to {@link OverworldVkTerrain} (GLSL compute kernels,
 * q-superchunk-port-0216), which replaced the OpenCL dispatcher after the fp64
 * bit-exact parity gate passed on the live RX 6400 (heightmap and block primers
 * 0-diff against {@link Mc1122CpuReference}; see {@code VkOverworldParityTest}).
 * The Vulkan path is fp64-only: without an fp64-capable Vulkan device this
 * batcher reports not-ready and every batch degrades transparently to
 * {@link Mc1122CpuReference} so worldgen never crashes.
 */
public final class GpuTerrainBatcher implements AutoCloseable {

    private static final Logger LOGGER = VkComputeBackend.LOGGER;

    /**
     * Batch-size thresholds re-measured for the Vulkan path on 2026-12-13
     * (q-superchunk-port-0237) on AMD Radeon RX 6400 (RADV NAVI24, fp64),
     * PC live run {@code VkBatchSteadyBenchTest} (seed -4172144997902289642,
     * vanillaDefault settings, GPU median of 5 reps, CPU median of 3 reps,
     * program cache warm after the q-0237 cache-eviction fix in
     * {@link OverworldVkTerrain}; full table in
     * {@code ~/workspace/night-queue/superchunk-vkperf237-1213/RESULT-2026-12-13.md}):
     * per-chunk GPU time fell monotonically from 6.214 ms at K=1 to its
     * measured-range minimum 1.546 ms at K=128, while the CPU reference cost
     * 1.119 ms/chunk at K=128 (marginal GPU cost K=64-&gt;128 was
     * 1.45 ms/chunk, above the CPU marginal 1.12 ms/chunk). So on this device
     * the Vulkan path does not beat the CPU path at any K in 1..128; both
     * constants are set to the measured-range edge (128), the least-bad
     * batch, so callers accumulate as far as the measured range supports
     * instead of dispatching small batches that lose by up to 5.5x per chunk
     * (K=1 vs K=128). The previous values (2 / 32) came from the retired
     * OpenCL path on Intel UHD Graphics 630 (2026-12-05, q-0012) and do not
     * transfer to the Vulkan kernels.
     */
    public static final int MIN_EFFICIENT_BATCH_CHUNKS = 128;
    public static final int OPTIMAL_BATCH_CHUNKS = 128;

    private final OctaveTables tables;
    private final Settings settings;
    private final float[] biomeWeights;

    private static volatile boolean linkageDisabled = false;

    private volatile boolean gpuReady = false;
    private volatile boolean closed = false;

    public record BatchResult(
            int chunkCount,
            double[] heightMaps,
            char[] primers,
            boolean usedGpu,
            boolean fp32,
            long elapsedNanos
    ) {
    }

    /**
     * A GPU batch already submitted into a pipeline slot
     * (q-superchunk-port-0281 async readback). Complete it with
     * {@link #completeGpuBatch(PendingGpuBatch)} at first use of the
     * results; until then the GPU works while the caller does other
     * things.
     */
    public static final class PendingGpuBatch {
        private final OverworldVkTerrain.PendingBatch pending;
        private final int chunkCount;
        private final long startNanos;

        private PendingGpuBatch(OverworldVkTerrain.PendingBatch pending, int chunkCount, long startNanos) {
            this.pending = pending;
            this.chunkCount = chunkCount;
            this.startNanos = startNanos;
        }

        /** True once the GPU dispatch has finished (never blocks). */
        public boolean isComplete() {
            return pending.isComplete();
        }
    }

    /**
     * Whether the async pipeline shape is armed: config
     * {@code gpu.asyncReadback} on top of a pipeline depth above 1.
     * With it off, callers use the synchronous {@link #generateBatch}.
     */
    public boolean asyncPipelineArmed() {
        GpuConfig cfg = VkComputeBackend.config();
        return cfg.asyncReadback() && cfg.batchPipelineDepth() > 1;
    }

    /**
     * Submits a batch into a pipeline slot without waiting for it.
     * Returns null when the GPU path is not ready or the submit failed,
     * so the caller can fall back to {@link #generateBatch} (which
     * itself degrades to the CPU reference).
     */
    public PendingGpuBatch trySubmitGpuBatch(
            int[] chunkCoords, float[] biomeBaseHeights, float[] biomeHeightVars,
            char stoneStateId, char oceanStateId) {
        int numChunks = chunkCoords.length / 2;
        if (numChunks <= 0 || chunkCoords.length != numChunks * 2) {
            throw new IllegalArgumentException("chunkCoords length must be positive and even");
        }
        if (biomeBaseHeights.length != numChunks * Mc1122OverworldParams.BIOME_GRID_SIZE
                || biomeHeightVars.length != numChunks * Mc1122OverworldParams.BIOME_GRID_SIZE) {
            throw new IllegalArgumentException("biome arrays must have length numChunks * 100");
        }
        if (!isGpuReady()) {
            return null;
        }
        try {
            long start = System.nanoTime();
            OverworldVkTerrain.PendingBatch pending = OverworldVkTerrain.submitBatch(
                    tables, settings, chunkCoords, biomeBaseHeights, biomeHeightVars,
                    stoneStateId, oceanStateId);
            return new PendingGpuBatch(pending, numChunks, start);
        } catch (LinkageError e) {
            LOGGER.warn("GPU terrain batch submit hit fatal LinkageError ({} chunks); disabling GPU path: {}",
                    numChunks, e.toString());
            gpuReady = false;
            linkageDisabled = true;
            throw e;
        } catch (Exception e) {
            LOGGER.warn("GPU terrain batch submit failed ({} chunks); falling back: {}",
                    numChunks, e.toString());
            gpuReady = false;
            return null;
        }
    }

    /**
     * Waits for a submitted batch and returns its results, or null on
     * failure (the GPU path is then marked not-ready, mirroring
     * {@link #tryGenerateGpuBatch}).
     */
    public BatchResult completeGpuBatch(PendingGpuBatch batch) {
        try {
            OverworldVkTerrain.BatchOutput out = batch.pending.awaitOutput();
            return new BatchResult(batch.chunkCount, out.heightMaps(), out.primers(),
                    true, false, System.nanoTime() - batch.startNanos);
        } catch (LinkageError e) {
            LOGGER.warn("GPU terrain batch readback hit fatal LinkageError ({} chunks); disabling GPU path: {}",
                    batch.chunkCount, e.toString());
            gpuReady = false;
            linkageDisabled = true;
            throw e;
        } catch (Exception e) {
            LOGGER.warn("GPU terrain batch readback failed ({} chunks); falling back: {}",
                    batch.chunkCount, e.toString());
            gpuReady = false;
            return null;
        }
    }

    public GpuTerrainBatcher(OctaveTables tables, Settings settings) {
        this.tables = tables;
        this.settings = settings;
        this.biomeWeights = Mc1122OverworldParams.computeBiomeWeights();
        initGpuResources();
    }

    public static GpuTerrainBatcher forSeed(long worldSeed, Settings settings) {
        return new GpuTerrainBatcher(OctaveTables.fromWorldSeed(worldSeed), settings);
    }

    public boolean isGpuReady() {
        return gpuReady && !closed && !linkageDisabled && VkComputeBackend.isAvailable();
    }

    private void initGpuResources() {
        // The Vulkan kernels are fp64-only (bit-exact gate, q-0216); an
        // fp32-only Vulkan device stays on the CPU path by design.
        this.gpuReady = !linkageDisabled && VkComputeBackend.isAvailable() && VkComputeBackend.isFp64();
    }

    /**
     * Generates Overworld heightmaps and raw stone/ocean {@code ChunkPrimer} block arrays for a
     * batch of {@code K} chunks.
     *
     * @param chunkCoords      {@code [K * 2]} pairs of {@code (chunkX, chunkZ)}
     * @param biomeBaseHeights {@code [K * 100]} 10×10 biome base heights per chunk
     * @param biomeHeightVars  {@code [K * 100]} 10×10 biome height variations per chunk
     * @param stoneStateId     {@code Block.BLOCK_STATE_IDS.get(STONE)}
     * @param oceanStateId     {@code Block.BLOCK_STATE_IDS.get(WATER/LAVA)}
     */
    public synchronized BatchResult generateBatch(
            int[] chunkCoords,
            float[] biomeBaseHeights,
            float[] biomeHeightVars,
            char stoneStateId,
            char oceanStateId) {
        long start = System.nanoTime();
        BatchResult gpu = tryGenerateGpuBatch(chunkCoords, biomeBaseHeights, biomeHeightVars,
                stoneStateId, oceanStateId);
        return gpu != null ? gpu : runOnCpu(chunkCoords.length / 2, chunkCoords,
                biomeBaseHeights, biomeHeightVars, stoneStateId, oceanStateId, start);
    }

    /** Returns null on GPU failure so the game can continue in its own terrain generator. */
    public synchronized BatchResult tryGenerateGpuBatch(
            int[] chunkCoords, float[] biomeBaseHeights, float[] biomeHeightVars,
            char stoneStateId, char oceanStateId) {
        int numChunks = chunkCoords.length / 2;
        if (numChunks <= 0 || chunkCoords.length != numChunks * 2) {
            throw new IllegalArgumentException("chunkCoords length must be positive and even");
        }
        if (biomeBaseHeights.length != numChunks * Mc1122OverworldParams.BIOME_GRID_SIZE
                || biomeHeightVars.length != numChunks * Mc1122OverworldParams.BIOME_GRID_SIZE) {
            throw new IllegalArgumentException("biome arrays must have length numChunks * 100");
        }
        if (!isGpuReady()) {
            return null;
        }

        try {
            long start = System.nanoTime();
            OverworldVkTerrain.BatchOutput out = OverworldVkTerrain.generateBatch(
                    tables, settings, chunkCoords, biomeBaseHeights, biomeHeightVars,
                    stoneStateId, oceanStateId);
            return new BatchResult(numChunks, out.heightMaps(), out.primers(),
                    true, false, System.nanoTime() - start);
        } catch (LinkageError e) {
            LOGGER.warn("GPU terrain batch hit fatal LinkageError ({} chunks); disabling GPU path: {}",
                    numChunks, e.toString());
            gpuReady = false;
            linkageDisabled = true;
            throw e;
        } catch (Exception e) {
            LOGGER.warn("GPU terrain batch failed ({} chunks); falling back to CPU: {}",
                    numChunks, e.toString());
            gpuReady = false;
            return null;
        }
    }

    private BatchResult runOnCpu(
            int numChunks,
            int[] chunkCoords,
            float[] biomeBaseHeights,
            float[] biomeHeightVars,
            char stoneStateId,
            char oceanStateId,
            long startNanos) {
        double[] heightMaps = new double[numChunks * Mc1122OverworldParams.HEIGHTMAP_SIZE];
        char[] primers = new char[numChunks * Mc1122OverworldParams.PRIMER_SIZE];

        for (int c = 0; c < numChunks; c++) {
            double[] hm = Mc1122CpuReference.generateHeightmap(
                    tables, settings, biomeWeights,
                    chunkCoords[c * 2], chunkCoords[c * 2 + 1],
                    biomeBaseHeights, biomeHeightVars, c * Mc1122OverworldParams.BIOME_GRID_SIZE);
            System.arraycopy(hm, 0, heightMaps, c * Mc1122OverworldParams.HEIGHTMAP_SIZE, hm.length);
            Mc1122CpuReference.setBlocksInChunk(
                    hm, settings.seaLevel(), stoneStateId, oceanStateId,
                    primers, c * Mc1122OverworldParams.PRIMER_SIZE);
        }

        return new BatchResult(numChunks, heightMaps, primers, false, false, System.nanoTime() - startNanos);
    }

    @Override
    public synchronized void close() {
        closed = true;
        gpuReady = false;
    }
}
