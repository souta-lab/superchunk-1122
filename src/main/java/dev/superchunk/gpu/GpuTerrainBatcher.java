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
     * Batch-size thresholds measured 2026-12-05 on Intel UHD Graphics 630 / OpenCL 3.0 NEO
     * (driver 24.35.030872), PC live run {@code ~/junit-direct7.log} (q-superchunk-port-0012):
     * per-chunk p50 was 2.442 ms at K=1 against vanilla 1.710 ms/chunk, first beat vanilla at
     * K=2 (1.155 ms), and bottomed out at K=32 (0.187 ms). A GPU batch smaller than
     * {@link #MIN_EFFICIENT_BATCH_CHUNKS} loses to the CPU path on that device; batching
     * callers should accumulate up to {@link #OPTIMAL_BATCH_CHUNKS}. Full table:
     * docs/SUPERCHUNK-PHASE2B-GPU7-PC-2026-12-05.md. (Measured on the retired
     * OpenCL path; the Vulkan path inherits the thresholds until it is
     * re-measured — the batching shape, not the device, dominates them.)
     */
    public static final int MIN_EFFICIENT_BATCH_CHUNKS = 2;
    public static final int OPTIMAL_BATCH_CHUNKS = 32;

    private final OctaveTables tables;
    private final Settings settings;
    private final float[] biomeWeights;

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
        return gpuReady && !closed && VkComputeBackend.isAvailable();
    }

    private void initGpuResources() {
        // The Vulkan kernels are fp64-only (bit-exact gate, q-0216); an
        // fp32-only Vulkan device stays on the CPU path by design.
        this.gpuReady = VkComputeBackend.isAvailable() && VkComputeBackend.isFp64();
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
        } catch (Exception | LinkageError e) {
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
