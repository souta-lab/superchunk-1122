package dev.superchunk.gpu;

import dev.superchunk.worldgen.MinableRuns;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Bit-exact parity of the Vulkan-compute MinableRuns kernel against the
 * CPU {@link MinableRuns#run} (q-superchunk-port-0215), using the same
 * randomized case generator as {@code MinableRunsTest}.
 *
 * <p>Skips when no shaderFloat64 Vulkan device is present, unless
 * {@code -Dsuperchunk.test.requireVulkan=true} turns the skip into a
 * failure (same pattern as the OpenCL live tests, q-0065).
 */
class VkMinableRunsParityTest {

    @BeforeAll
    static void initBackend() {
        VkComputeBackend.init(new GpuConfig(true, FpMode.FP64, "", 32, 500, 8, 1200, 64, 1, false));
        if (Boolean.getBoolean("superchunk.test.requireVulkan")) {
            assertTrue(VkComputeBackend.isAvailable() && VkComputeBackend.isFp64(),
                    "required shaderFloat64 Vulkan device unavailable");
        }
        assumeTrue(VkComputeBackend.isAvailable() && VkComputeBackend.isFp64(),
                "no shaderFloat64 Vulkan device");
    }

    @AfterAll
    static void shutdownBackend() {
        VkComputeBackend.shutdown();
    }

    @Test
    void vkRunsMatchCpuBitExact() {
        int n = 8192;
        double[] s = new double[n];
        double[] c = new double[n];
        double[] r = new double[n];
        int[] min = new int[n];
        int[] max = new int[n];
        // Same case distribution as MinableRunsTest.runMatchesBruteForceSphereTest.
        Random rand = new Random(0x5EED_1212L);
        for (int i = 0; i < n; i++) {
            s[i] = rand.nextDouble();
            c[i] = -20.0 + rand.nextDouble() * 340.0;
            r[i] = 0.05 + rand.nextDouble() * 24.0;
            min[i] = (int) Math.floor(c[i] - r[i]) - 2;
            max[i] = (int) Math.ceil(c[i] + r[i]) + 2;
        }

        long[] gpu = MinableRunsVk.computeRuns(s, c, r, min, max);
        for (int i = 0; i < n; i++) {
            long expected = MinableRuns.run(s[i], c[i], r[i], min[i], max[i]);
            assertEquals(expected, gpu[i],
                    "case " + i + " s=" + s[i] + " c=" + c[i] + " r=" + r[i]
                            + " min=" + min[i] + " max=" + max[i]);
        }
    }
}
