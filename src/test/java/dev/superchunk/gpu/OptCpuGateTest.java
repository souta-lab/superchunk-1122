package dev.superchunk.gpu;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Bit-exact gate for the CPU side of the optimization harness
 * (superchunk-optloop-1213, CPU extension).
 *
 * <p>The CPU candidate under evaluation is the production CPU terrain path:
 * {@code GpuTerrainBatcher.runOnCpu}, i.e. {@link Mc1122CpuReference}
 * ({@code generateHeightmap} + {@code setBlocksInChunk}) driven per chunk.
 * {@link OptCorpus#runCpu} reproduces that loop exactly, so for every case
 * in the manifest this gate requires the CPU path's output hash to equal
 * the frozen expected SHA-256 (which was pinned from the current CPU
 * implementation's output at harness construction time). Any mismatch
 * rejects the candidate, no exceptions.
 *
 * <p>Unlike {@link OptGateTest} this gate needs no Vulkan device, so it
 * also runs on the VM and in CI. Manifest source is the same as
 * {@link OptGateTest}: {@code -Dsuperchunk.opt.manifest=<path>} for the
 * unpublished holdout, otherwise the frozen in-repo corpus.
 */
class OptCpuGateTest {

    @Test
    void cpuOutputsMatchFrozenHashes() throws Exception {
        List<OptCorpus.Case> cases = OptGateTest.loadManifest();
        List<String> failures = new ArrayList<>();
        for (OptCorpus.Case c : cases) {
            String cpuHash = OptCorpus.sha256Hex(OptCorpus.runCpu(c));
            boolean ok = cpuHash.equals(c.expectedSha256());
            System.out.printf("OPTCPUGATE case=%s kernel=%s chunks=%d cpuHash=%s bitExact=%s%n",
                    c.id(), c.kernel(), c.chunks(), cpuHash, ok);
            if (!ok) {
                failures.add(c.id() + ": CPU output is not bit-exact (expected "
                        + c.expectedSha256() + ", got " + cpuHash + ")");
            }
        }
        assertTrue(failures.isEmpty(), String.join("; ", failures));
        System.out.println("OPTCPUGATE result=PASS cases=" + cases.size());
    }
}
