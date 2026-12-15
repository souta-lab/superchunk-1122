package dev.superchunk.gpu;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Score measurement for the optimization harness (superchunk-optloop-1213).
 *
 * <p>Benches one manifest case (default: the first case; override with
 * {@code -Dsuperchunk.opt.benchCase=<id>}) on the Vulkan path: 2 warmup
 * reps discarded, then 7 timed reps of {@link OverworldVkTerrain#generateBatch}
 * (host-side nanoTime around the whole call, same convention as
 * {@link VkBatchSteadyBenchTest}). The score is the median per-chunk time.
 * The gate driver runs this once against the frozen corpus manifest and
 * once against the unpublished holdout manifest; adoption requires the
 * improvement to generalize to the holdout (anti-overfit rule).
 *
 * <p>Not a correctness gate ({@link OptGateTest} is); this class only
 * asserts the output shape is sane.
 */
class OptBenchTest {

    private static final int WARMUP_REPS = 2;
    private static final int TIMED_REPS = 7;

    @BeforeAll
    static void initBackend() {
        VkComputeBackend.init(new GpuConfig(true, FpMode.FP64, "", 32, 500, 8, 1200, 64, 1, false));
        if (Boolean.getBoolean("superchunk.test.requireVulkan")) {
            assertTrue(VkComputeBackend.isAvailable() && VkComputeBackend.isFp64(),
                    "required shaderFloat64 Vulkan device unavailable");
        }
        assumeTrue(VkComputeBackend.isAvailable() && VkComputeBackend.isFp64(),
                "no shaderFloat64 Vulkan device");
        System.out.println("OPTBENCH device=" + VkComputeBackend.deviceName());
    }

    @AfterAll
    static void shutdownBackend() {
        VkComputeBackend.shutdown();
    }

    @Test
    void benchPrimaryCase() throws Exception {
        List<OptCorpus.Case> cases = OptGateTest.loadManifest();
        String wanted = System.getProperty("superchunk.opt.benchCase");
        OptCorpus.Case target = cases.get(0);
        if (wanted != null && !wanted.isBlank()) {
            for (OptCorpus.Case c : cases) {
                if (c.id().equals(wanted)) {
                    target = c;
                    break;
                }
            }
        }
        final OptCorpus.Case benchCase = target;

        Mc1122NoiseParity.TestBatch batch = Mc1122NoiseParity.buildTestBatch(benchCase.seed(), benchCase.chunks());
        Mc1122OverworldParams.OctaveTables tables =
                Mc1122OverworldParams.OctaveTables.fromWorldSeed(benchCase.seed());

        for (int i = 0; i < WARMUP_REPS; i++) {
            OverworldVkTerrain.generateBatch(tables, benchCase.settings(),
                    batch.chunkCoords(), batch.biomeBaseHeights(), batch.biomeHeightVars(),
                    Mc1122NoiseParity.TEST_STONE_ID, Mc1122NoiseParity.TEST_WATER_ID);
        }
        List<Double> repsMs = new ArrayList<>();
        for (int r = 0; r < TIMED_REPS; r++) {
            long s = System.nanoTime();
            OverworldVkTerrain.BatchOutput out = OverworldVkTerrain.generateBatch(
                    tables, benchCase.settings(),
                    batch.chunkCoords(), batch.biomeBaseHeights(), batch.biomeHeightVars(),
                    Mc1122NoiseParity.TEST_STONE_ID, Mc1122NoiseParity.TEST_WATER_ID);
            repsMs.add((System.nanoTime() - s) / 1e6);
            assertEquals(benchCase.chunks() * Mc1122OverworldParams.HEIGHTMAP_SIZE,
                    out.heightMaps().length);
            assertEquals(benchCase.chunks() * Mc1122OverworldParams.PRIMER_SIZE,
                    out.primers().length);
        }
        List<Double> sorted = new ArrayList<>(repsMs);
        Collections.sort(sorted);
        double medianMs = sorted.get(sorted.size() / 2);
        System.out.printf("OPTBENCH case=%s kernel=%s chunks=%d repsMs=%s medianMs=%.3f perChunkMs=%.4f%n",
                benchCase.id(), benchCase.kernel(), benchCase.chunks(),
                repsMs, medianMs, medianMs / benchCase.chunks());
    }
}
