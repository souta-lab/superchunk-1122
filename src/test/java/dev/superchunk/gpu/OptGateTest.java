package dev.superchunk.gpu;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Bit-exact gate for the optimization harness (superchunk-optloop-1213).
 *
 * <p>For every case in the manifest, the CPU twin's output hash must equal
 * the frozen expected hash (oracle integrity: the reference itself may not
 * drift), and the Vulkan candidate's output hash must equal it too
 * (bit-exact gate: any mismatch rejects the candidate, no exceptions).
 *
 * <p>Manifest source: {@code -Dsuperchunk.opt.manifest=<path>} for an
 * external manifest (the unpublished holdout), otherwise the frozen
 * in-repo corpus {@code /optharness/corpus-manifest.txt}.
 *
 * <p>Skips when no shaderFloat64 Vulkan device is present, unless
 * {@code -Dsuperchunk.test.requireVulkan=true} turns the skip into a
 * failure (same pattern as {@link VkOverworldParityTest}).
 */
class OptGateTest {

    @BeforeAll
    static void initBackend() {
        VkComputeBackend.init(new GpuConfig(true, FpMode.FP64, "", 32, 500, 8, 1200, 64, 1, false));
        if (Boolean.getBoolean("superchunk.test.requireVulkan")) {
            assertTrue(VkComputeBackend.isAvailable() && VkComputeBackend.isFp64(),
                    "required shaderFloat64 Vulkan device unavailable");
        }
        assumeTrue(VkComputeBackend.isAvailable() && VkComputeBackend.isFp64(),
                "no shaderFloat64 Vulkan device");
        System.out.println("OPTGATE device=" + VkComputeBackend.deviceName());
    }

    @AfterAll
    static void shutdownBackend() {
        VkComputeBackend.shutdown();
    }

    static List<OptCorpus.Case> loadManifest() throws Exception {
        String path = System.getProperty("superchunk.opt.manifest");
        List<String> lines;
        if (path != null && !path.isBlank()) {
            lines = Files.readAllLines(Path.of(path));
            System.out.println("OPTGATE manifest=" + path);
        } else {
            try (InputStream in = OptGateTest.class.getResourceAsStream("/optharness/corpus-manifest.txt")) {
                if (in == null) {
                    fail("corpus manifest resource missing");
                }
                lines = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
            }
            System.out.println("OPTGATE manifest=classpath:/optharness/corpus-manifest.txt");
        }
        return OptCorpus.parseManifest(lines);
    }

    @Test
    void allCasesBitExact() throws Exception {
        List<OptCorpus.Case> cases = loadManifest();
        List<String> failures = new ArrayList<>();
        for (OptCorpus.Case c : cases) {
            String cpuHash = OptCorpus.sha256Hex(OptCorpus.runCpu(c));
            boolean cpuOk = cpuHash.equals(c.expectedSha256());
            System.out.printf("OPTGATE case=%s kernel=%s chunks=%d cpuHash=%s oracleMatch=%s%n",
                    c.id(), c.kernel(), c.chunks(), cpuHash, cpuOk);
            if (!cpuOk) {
                failures.add(c.id() + ": CPU twin output drifted from frozen hash "
                        + c.expectedSha256() + " (got " + cpuHash + "); the oracle or the "
                        + "corpus changed, which invalidates the gate itself");
                continue;
            }
            String vkHash = OptCorpus.sha256Hex(OptCorpus.runVk(c));
            boolean vkOk = vkHash.equals(c.expectedSha256());
            System.out.printf("OPTGATE case=%s vkHash=%s bitExact=%s%n", c.id(), vkHash, vkOk);
            if (!vkOk) {
                failures.add(c.id() + ": Vulkan output is not bit-exact (expected "
                        + c.expectedSha256() + ", got " + vkHash + ")");
            }
        }
        assertTrue(failures.isEmpty(), String.join("; ", failures));
        System.out.println("OPTGATE result=PASS cases=" + cases.size());
    }
}
