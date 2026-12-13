package dev.superchunk.gpu;

import dev.superchunk.gpu.Mc1122NoiseParity.TestBatch;
import dev.superchunk.gpu.Mc1122OverworldParams.OctaveTables;
import dev.superchunk.gpu.Mc1122OverworldParams.Settings;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Steady-state per-chunk timing of the Vulkan Overworld batch path
 * (q-superchunk-port-0237): program cache warm, K=1..128, median of reps.
 * Prints BENCH lines; not a correctness gate (VkOverworldParityTest is).
 */
class VkBatchSteadyBenchTest {

    private static final long SEED = -4172144997902289642L;
    private static final int[] KS = {1, 2, 4, 8, 16, 32, 64, 128};
    private static final int GPU_REPS = 5;
    private static final int CPU_REPS = 3;

    @BeforeAll
    static void initBackend() {
        VkComputeBackend.init(new GpuConfig(true, FpMode.FP64, "", 32, 500, 8, 1200, 64, 1, false));
        if (Boolean.getBoolean("superchunk.test.requireVulkan")) {
            assertTrue(VkComputeBackend.isAvailable() && VkComputeBackend.isFp64(),
                    "required shaderFloat64 Vulkan device unavailable");
        }
        assumeTrue(VkComputeBackend.isAvailable() && VkComputeBackend.isFp64(),
                "no shaderFloat64 Vulkan device");
        System.out.println("BENCH device=" + VkComputeBackend.deviceName());
    }

    @AfterAll
    static void shutdownBackend() {
        VkComputeBackend.shutdown();
    }

    private static double median(List<Double> xs) {
        List<Double> s = new ArrayList<>(xs);
        Collections.sort(s);
        return s.get(s.size() / 2);
    }

    @Test
    void steadyStatePerChunk() {
        Settings settings = Settings.vanillaDefault();
        OctaveTables tables = OctaveTables.fromWorldSeed(SEED);
        float[] weights = Mc1122OverworldParams.computeBiomeWeights();

        // First-ever call includes GLSL->SPIR-V + pipeline compile (cached afterwards).
        TestBatch b1 = Mc1122NoiseParity.buildTestBatch(SEED, 1);
        long t0 = System.nanoTime();
        OverworldVkTerrain.generateBatch(tables, settings, b1.chunkCoords(),
                b1.biomeBaseHeights(), b1.biomeHeightVars(),
                Mc1122NoiseParity.TEST_STONE_ID, Mc1122NoiseParity.TEST_WATER_ID);
        double firstMs = (System.nanoTime() - t0) / 1e6;
        System.out.printf("BENCH firstCallK1_compileIncludedMs=%.3f%n", firstMs);

        // Warmup at K=32 (2 reps, discarded) so caches/allocator are steady.
        TestBatch bw = Mc1122NoiseParity.buildTestBatch(SEED, 32);
        for (int i = 0; i < 2; i++) {
            OverworldVkTerrain.generateBatch(tables, settings, bw.chunkCoords(),
                    bw.biomeBaseHeights(), bw.biomeHeightVars(),
                    Mc1122NoiseParity.TEST_STONE_ID, Mc1122NoiseParity.TEST_WATER_ID);
        }

        for (int k : KS) {
            TestBatch b = Mc1122NoiseParity.buildTestBatch(SEED, k);
            List<Double> gpuMs = new ArrayList<>();
            for (int r = 0; r < GPU_REPS; r++) {
                long s = System.nanoTime();
                OverworldVkTerrain.BatchOutput out = OverworldVkTerrain.generateBatch(
                        tables, settings, b.chunkCoords(), b.biomeBaseHeights(), b.biomeHeightVars(),
                        Mc1122NoiseParity.TEST_STONE_ID, Mc1122NoiseParity.TEST_WATER_ID);
                gpuMs.add((System.nanoTime() - s) / 1e6);
                assertTrue(out.heightMaps().length == k * Mc1122OverworldParams.HEIGHTMAP_SIZE);
            }
            List<Double> cpuMs = new ArrayList<>();
            for (int r = 0; r < CPU_REPS; r++) {
                long s = System.nanoTime();
                double[] hmAll = new double[k * Mc1122OverworldParams.HEIGHTMAP_SIZE];
                char[] primers = new char[k * Mc1122OverworldParams.PRIMER_SIZE];
                for (int c = 0; c < k; c++) {
                    double[] hm = Mc1122CpuReference.generateHeightmap(tables, settings, weights,
                            b.chunkCoords()[c * 2], b.chunkCoords()[c * 2 + 1],
                            b.biomeBaseHeights(), b.biomeHeightVars(),
                            c * Mc1122OverworldParams.BIOME_GRID_SIZE);
                    System.arraycopy(hm, 0, hmAll, c * Mc1122OverworldParams.HEIGHTMAP_SIZE, hm.length);
                    Mc1122CpuReference.setBlocksInChunk(hm, settings.seaLevel(),
                            Mc1122NoiseParity.TEST_STONE_ID, Mc1122NoiseParity.TEST_WATER_ID,
                            primers, c * Mc1122OverworldParams.PRIMER_SIZE);
                }
                cpuMs.add((System.nanoTime() - s) / 1e6);
            }
            double g = median(gpuMs), c = median(cpuMs);
            System.out.printf("BENCH K=%d gpuMedianMs=%.3f gpuPerChunkMs=%.4f gpuReps=%s cpuMedianMs=%.3f cpuPerChunkMs=%.4f cpuReps=%s speedup=%.3f%n",
                    k, g, g / k, gpuMs, c, c / k, cpuMs, c / g);
        }
    }
}
