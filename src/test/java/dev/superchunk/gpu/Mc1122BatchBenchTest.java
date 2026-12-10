package dev.superchunk.gpu;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Batch-size sweep for the Overworld GPU batcher (q-superchunk-port-0012).
 * Measures per-chunk wall time of {@link GpuTerrainBatcher#generateBatch} for
 * K = 1..128 on the live OpenCL device, to find the crossover against the
 * vanilla per-chunk cost. Not a parity test; results are printed only.
 */
class Mc1122BatchBenchTest {
    private static final long SEED = -4172144997902289642L;
    @TempDir Path cache;

    @BeforeEach
    void initOpenCL() {
        CLProgramCache.setCacheDir(cache);
        OpenCLBackend.init(new GpuConfig(true, FpMode.FP64,
                System.getProperty("superchunk.test.deviceFilter", ""), 32, 0, 8, 250, 64));
        if (Boolean.getBoolean("superchunk.test.requireOpenCL")) {
            assertTrue(OpenCLBackend.isAvailable(), "required fp64 OpenCL device unavailable");
        }
        assumeTrue(OpenCLBackend.isAvailable(), "no fp64 OpenCL device");
        System.out.println(OpenCLBackend.getDevice().describe());
    }

    @AfterEach
    void closeOpenCL() {
        OpenCLBackend.shutdown();
        CLProgramCache.setCacheDir(Path.of("config", "superchunk-gpu-cache"));
    }

    @Test
    void batchSweep() {
        int maxK = 128;
        int[] coords = new int[maxK * 2];
        for (int i = 0; i < maxK; i++) {
            coords[i * 2] = i * 37 - 2048;
            coords[i * 2 + 1] = i * 91 - 2048;
        }
        float[] base = new float[maxK * Mc1122OverworldParams.BIOME_GRID_SIZE];
        float[] var = new float[maxK * Mc1122OverworldParams.BIOME_GRID_SIZE];
        Arrays.fill(base, 0.5f);
        Arrays.fill(var, 0.2f);

        try (GpuTerrainBatcher batcher = GpuTerrainBatcher.forSeed(SEED, Mc1122OverworldParams.Settings.vanillaDefault())) {
            assertTrue(batcher.isGpuReady(), "batcher not GPU ready");
            int[] ks = {1, 2, 4, 8, 16, 32, 64, 128};
            for (int k : ks) {
                int[] c = Arrays.copyOf(coords, k * 2);
                float[] b = Arrays.copyOf(base, k * Mc1122OverworldParams.BIOME_GRID_SIZE);
                float[] v = Arrays.copyOf(var, k * Mc1122OverworldParams.BIOME_GRID_SIZE);
                // Warmup: 3 full batches (also covers first-dispatch cost).
                for (int w = 0; w < 3; w++) {
                    GpuTerrainBatcher.BatchResult r = batcher.generateBatch(c, b, v, (char) 1, (char) 2);
                    assertTrue(r.usedGpu(), "fell back to CPU at K=" + k);
                }
                int reps = Math.max(5, 256 / k);
                long[] perChunk = new long[reps];
                for (int r = 0; r < reps; r++) {
                    long start = System.nanoTime();
                    GpuTerrainBatcher.BatchResult res = batcher.generateBatch(c, b, v, (char) 1, (char) 2);
                    long elapsed = System.nanoTime() - start;
                    assertTrue(res.usedGpu(), "fell back to CPU at K=" + k);
                    perChunk[r] = elapsed / k;
                }
                Arrays.sort(perChunk);
                double p50 = perChunk[reps / 2] / 1e6;
                double p95 = perChunk[(int) (reps * 0.95)] / 1e6;
                System.out.printf(Locale.ROOT,
                        "BENCH K=%d reps=%d per-chunk p50 %.3f ms p95 %.3f ms%n", k, reps, p50, p95);
            }
        }
    }
}
