package dev.superchunk.gpu;

import dev.superchunk.gpu.Mc1122OverworldParams.OctaveTables;
import dev.superchunk.worldgen.FastRandom;
import dev.superchunk.gpu.Mc1122OverworldParams.Settings;

import java.util.Random;

/**
 * Bit-exact fp64 parity verification harness for SuperChunk 1.12.2 GPU terrain kernels.
 *
 * <p>{@link #verifyVulkan} runs the GLSL kernel ports on a live shaderFloat64
 * Vulkan device ({@link OverworldVkTerrain}) and compares every heightmap
 * {@code double} bit-for-bit and every block {@code char} against
 * {@link Mc1122CpuReference} (q-superchunk-port-0216). The OpenCL modes that
 * preceded it (live-device and HostC source compilation) were retired with
 * the OpenCL backend once the Vulkan gate passed.
 */
public final class Mc1122NoiseParity {

    public static final char TEST_STONE_ID = 16;   // vanilla stone blockstate id (1 << 4)
    public static final char TEST_WATER_ID = 144;  // vanilla water blockstate id (9 << 4)

    private Mc1122NoiseParity() {
    }

    public record ParityReport(
            String mode,
            long worldSeed,
            boolean amplified,
            int chunkCount,
            long totalHeightmapSamples,
            long heightmapBitMismatches,
            double maxHeightmapAbsDiff,
            long totalBlocks,
            long blockMismatches,
            long cpuNanos,
            long kernelNanos
    ) {
        public boolean isBitExact() {
            return heightmapBitMismatches == 0L && blockMismatches == 0L;
        }

        public String summary() {
            return String.format(
                    "[%s] seed=%d amplified=%s chunks=%d | heightmap=%d (bitDiffs=%d, maxAbsDiff=%.3e) | "
                            + "blocks=%d (diffs=%d) | cpu=%.1f ms, kernel=%.1f ms",
                    mode, worldSeed, amplified, chunkCount,
                    totalHeightmapSamples, heightmapBitMismatches, maxHeightmapAbsDiff,
                    totalBlocks, blockMismatches,
                    cpuNanos / 1e6, kernelNanos / 1e6
            );
        }
    }

    /** Deterministic test fixture with diverse vanilla biome heights/variations and chunk coords. */
    public record TestBatch(int[] chunkCoords, float[] biomeBaseHeights, float[] biomeHeightVars) {
    }

    // Representative vanilla 1.12.2 (baseHeight, heightVariation) pairs:
    // Deep Ocean, Ocean, River, Swamp, Plains, Forest, Desert, Extreme Hills, Savanna Plateau, Mesa Plateau
    private static final float[] SAMPLE_BASE_HEIGHTS = {
            -1.8F, -1.0F, -0.5F, -0.2F, 0.125F, 0.1F, 0.125F, 1.0F, 1.5F, 1.5F
    };
    private static final float[] SAMPLE_HEIGHT_VARS = {
            0.1F, 0.1F, 0.0F, 0.1F, 0.05F, 0.2F, 0.05F, 0.5F, 0.025F, 0.025F
    };

    public static TestBatch buildTestBatch(long seed, int chunkCount) {
        // Thread-confined local Random (created, consumed and discarded in this
        // call): FastRandom is bit-identical here, see q-superchunk-port-0221.
        Random r = new FastRandom(seed ^ 0x517CC1B727220A95L);
        int[] coords = new int[chunkCount * 2];
        float[] base = new float[chunkCount * Mc1122OverworldParams.BIOME_GRID_SIZE];
        float[] var = new float[chunkCount * Mc1122OverworldParams.BIOME_GRID_SIZE];

        for (int c = 0; c < chunkCount; c++) {
            int cx;
            int cz;
            if (c < 16) {
                // Origin neighborhood (-2..+1)
                cx = (c % 4) - 2;
                cz = (c / 4) - 2;
            } else if (c < 24) {
                // Large coordinates exercising `% 16777216L` octave wrap
                cx = (c % 2 == 0 ? 1 : -1) * (100_000 + c * 137);
                cz = (c % 3 == 0 ? -1 : 1) * (250_000 + c * 251);
            } else {
                cx = r.nextInt(40_001) - 20_000;
                cz = r.nextInt(40_001) - 20_000;
            }
            coords[c * 2] = cx;
            coords[c * 2 + 1] = cz;

            int bOff = c * Mc1122OverworldParams.BIOME_GRID_SIZE;
            // Mix smooth and sharp biome transitions across the 10x10 grid
            int primary = r.nextInt(SAMPLE_BASE_HEIGHTS.length);
            int secondary = r.nextInt(SAMPLE_BASE_HEIGHTS.length);
            for (int i = 0; i < Mc1122OverworldParams.BIOME_GRID_SIZE; i++) {
                int pick = (r.nextInt(4) == 0) ? r.nextInt(SAMPLE_BASE_HEIGHTS.length)
                        : ((i % 10) < 5 ? primary : secondary);
                base[bOff + i] = SAMPLE_BASE_HEIGHTS[pick];
                var[bOff + i] = SAMPLE_HEIGHT_VARS[pick];
            }
        }
        return new TestBatch(coords, base, var);
    }

    /**
     * Runs live Vulkan-compute parity check against {@link Mc1122CpuReference}
     * (GLSL kernel ports, q-superchunk-port-0216). Returns {@code null} if no
     * shaderFloat64 Vulkan device is available. The caller owns
     * {@link VkComputeBackend} init/shutdown.
     */
    public static ParityReport verifyVulkan(long worldSeed, int chunkCount, Settings settings) {
        if (!VkComputeBackend.isAvailable() || !VkComputeBackend.isFp64()) {
            return null;
        }
        OctaveTables tables = OctaveTables.fromWorldSeed(worldSeed);
        float[] weights = Mc1122OverworldParams.computeBiomeWeights();
        TestBatch batch = buildTestBatch(worldSeed, chunkCount);

        long cpuStart = System.nanoTime();
        double[] refHm = new double[chunkCount * Mc1122OverworldParams.HEIGHTMAP_SIZE];
        char[] refPrimers = new char[chunkCount * Mc1122OverworldParams.PRIMER_SIZE];
        for (int c = 0; c < chunkCount; c++) {
            double[] hm = Mc1122CpuReference.generateHeightmap(
                    tables, settings, weights,
                    batch.chunkCoords()[c * 2], batch.chunkCoords()[c * 2 + 1],
                    batch.biomeBaseHeights(), batch.biomeHeightVars(),
                    c * Mc1122OverworldParams.BIOME_GRID_SIZE);
            System.arraycopy(hm, 0, refHm, c * Mc1122OverworldParams.HEIGHTMAP_SIZE, hm.length);
            Mc1122CpuReference.setBlocksInChunk(
                    hm, settings.seaLevel(), TEST_STONE_ID, TEST_WATER_ID,
                    refPrimers, c * Mc1122OverworldParams.PRIMER_SIZE);
        }
        long cpuNanos = System.nanoTime() - cpuStart;

        OverworldVkTerrain.BatchOutput out = OverworldVkTerrain.generateBatch(
                tables, settings,
                batch.chunkCoords(), batch.biomeBaseHeights(), batch.biomeHeightVars(),
                TEST_STONE_ID, TEST_WATER_ID);
        String mode = "Vulkan-fp64(" + VkComputeBackend.deviceName() + ")";
        return compareOutputs(mode, worldSeed, settings.amplified(), chunkCount,
                refHm, refPrimers, out.heightMaps(), out.primers(), cpuNanos, out.elapsedNanos());
    }

    private static ParityReport compareOutputs(
            String mode, long worldSeed, boolean amplified, int chunkCount,
            double[] refHm, char[] refPrimers,
            double[] actHm, char[] actPrimers,
            long cpuNanos, long kernelNanos) {
        long hmBitDiffs = 0L;
        double maxAbsDiff = 0.0;
        for (int i = 0; i < refHm.length; i++) {
            if (Double.doubleToRawLongBits(refHm[i]) != Double.doubleToRawLongBits(actHm[i])) {
                hmBitDiffs++;
                double d = Math.abs(refHm[i] - actHm[i]);
                if (d > maxAbsDiff) {
                    maxAbsDiff = d;
                }
            }
        }

        long blockDiffs = 0L;
        for (int i = 0; i < refPrimers.length; i++) {
            if (refPrimers[i] != actPrimers[i]) {
                blockDiffs++;
            }
        }

        return new ParityReport(
                mode, worldSeed, amplified, chunkCount,
                refHm.length, hmBitDiffs, maxAbsDiff,
                refPrimers.length, blockDiffs,
                cpuNanos, kernelNanos
        );
    }
}
