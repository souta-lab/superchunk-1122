package dev.superchunk.gpu;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Score measurement for the CPU side of the optimization harness
 * (superchunk-optloop-1213, CPU extension).
 *
 * <p>Benches one manifest case (selected with
 * {@code -Dsuperchunk.opt.benchCase=<id>}, same selector as
 * {@link OptBenchTest}) on the production CPU terrain path: the per-chunk
 * loop of {@code GpuTerrainBatcher.runOnCpu} over
 * {@link Mc1122CpuReference}, with octave tables / biome weights / test
 * batch built once up front and output arrays allocated inside the timed
 * region, exactly as in {@link OptCorpus#runCpu} and in the CPU arm of
 * {@link VkBatchSteadyBenchTest} (the q-0237 measurement convention).
 * 2 warmup reps are discarded, then 7 timed reps; the score is the median
 * per-chunk time (host-side nanoTime). The last rep's output is hashed and
 * checked against the case's frozen expected hash, so the timed
 * computation is provably the gated computation.
 *
 * <p>Skipped unless {@code -Dsuperchunk.opt.benchCase} is set: this is a
 * score measurement, not a correctness gate ({@link OptCpuGateTest} is),
 * and it must not run as part of the standard test suite.
 */
class OptCpuBenchTest {

    private static final int WARMUP_REPS = 2;
    private static final int TIMED_REPS = 7;

    @BeforeAll
    static void requireBenchSelection() {
        String wanted = System.getProperty("superchunk.opt.benchCase");
        assumeTrue(wanted != null && !wanted.isBlank(),
                "score measurement only: set -Dsuperchunk.opt.benchCase=<id> to run");
    }

    @Test
    void benchPrimaryCaseCpu() throws Exception {
        List<OptCorpus.Case> cases = OptGateTest.loadManifest();
        String wanted = System.getProperty("superchunk.opt.benchCase");
        OptCorpus.Case target = cases.get(0);
        for (OptCorpus.Case c : cases) {
            if (c.id().equals(wanted)) {
                target = c;
                break;
            }
        }
        final OptCorpus.Case benchCase = target;
        if (!"overworld".equals(benchCase.kernel())) {
            throw new IllegalArgumentException("kernel not implemented in harness v1: " + benchCase.kernel());
        }

        Mc1122OverworldParams.OctaveTables tables =
                Mc1122OverworldParams.OctaveTables.fromWorldSeed(benchCase.seed());
        Mc1122OverworldParams.Settings settings = benchCase.settings();
        float[] weights = Mc1122OverworldParams.computeBiomeWeights();
        Mc1122NoiseParity.TestBatch batch =
                Mc1122NoiseParity.buildTestBatch(benchCase.seed(), benchCase.chunks());

        double[] hmAll = null;
        char[] primers = null;
        List<Double> repsMs = new ArrayList<>();
        for (int r = 0; r < WARMUP_REPS + TIMED_REPS; r++) {
            long s = System.nanoTime();
            hmAll = new double[benchCase.chunks() * Mc1122OverworldParams.HEIGHTMAP_SIZE];
            primers = new char[benchCase.chunks() * Mc1122OverworldParams.PRIMER_SIZE];
            for (int i = 0; i < benchCase.chunks(); i++) {
                double[] hm = Mc1122CpuReference.generateHeightmap(
                        tables, settings, weights,
                        batch.chunkCoords()[i * 2], batch.chunkCoords()[i * 2 + 1],
                        batch.biomeBaseHeights(), batch.biomeHeightVars(),
                        i * Mc1122OverworldParams.BIOME_GRID_SIZE);
                System.arraycopy(hm, 0, hmAll, i * Mc1122OverworldParams.HEIGHTMAP_SIZE, hm.length);
                Mc1122CpuReference.setBlocksInChunk(
                        hm, settings.seaLevel(),
                        Mc1122NoiseParity.TEST_STONE_ID, Mc1122NoiseParity.TEST_WATER_ID,
                        primers, i * Mc1122OverworldParams.PRIMER_SIZE);
            }
            if (r >= WARMUP_REPS) {
                repsMs.add((System.nanoTime() - s) / 1e6);
            }
        }
        assertEquals(benchCase.chunks() * Mc1122OverworldParams.HEIGHTMAP_SIZE, hmAll.length);
        assertEquals(benchCase.chunks() * Mc1122OverworldParams.PRIMER_SIZE, primers.length);
        assertEquals(benchCase.expectedSha256(),
                OptCorpus.sha256Hex(new OptCorpus.Outputs(hmAll, primers)),
                "benched CPU output drifted from the frozen hash for case " + benchCase.id());

        List<Double> sorted = new ArrayList<>(repsMs);
        Collections.sort(sorted);
        double medianMs = sorted.get(sorted.size() / 2);
        System.out.printf("OPTCPUBENCH case=%s kernel=%s chunks=%d repsMs=%s medianMs=%.3f perChunkMs=%.4f%n",
                benchCase.id(), benchCase.kernel(), benchCase.chunks(),
                repsMs, medianMs, medianMs / benchCase.chunks());
    }
}
