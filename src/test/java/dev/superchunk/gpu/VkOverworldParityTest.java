package dev.superchunk.gpu;

import dev.superchunk.gpu.Mc1122NoiseParity.ParityReport;
import dev.superchunk.gpu.Mc1122OverworldParams.Settings;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Bit-exact fp64 parity of the Vulkan-compute Overworld kernels
 * (GLSL ports, q-superchunk-port-0216) against
 * {@link Mc1122CpuReference}, gated through
 * {@link Mc1122NoiseParity#verifyVulkan} with the same seed and chunk
 * count as the HostC exact-.cl gate.
 *
 * <p>Skips when no shaderFloat64 Vulkan device is present, unless
 * {@code -Dsuperchunk.test.requireVulkan=true} turns the skip into a
 * failure (same pattern as the OpenCL live tests, q-0065).
 */
class VkOverworldParityTest {

    @BeforeAll
    static void initBackend() {
        VkComputeBackend.init(new GpuConfig(true, FpMode.FP64, "", 32, 500, 8, 1200, 64, 1, false));
        if (Boolean.getBoolean("superchunk.test.requireVulkan")) {
            assertTrue(VkComputeBackend.isAvailable() && VkComputeBackend.isFp64(),
                    "required shaderFloat64 Vulkan device unavailable");
        }
        assumeTrue(VkComputeBackend.isAvailable() && VkComputeBackend.isFp64(),
                "no shaderFloat64 Vulkan device");
        System.out.println("Vulkan compute device: " + VkComputeBackend.deviceName());
    }

    @AfterAll
    static void shutdownBackend() {
        VkComputeBackend.shutdown();
    }

    @Test
    void vkOverworldParityDefault256Chunks() {
        ParityReport report = Mc1122NoiseParity.verifyVulkan(
                -4172144997902289642L, 256, Settings.vanillaDefault());
        assertNotNull(report, "Vulkan device present but verifyVulkan returned null");
        System.out.println(report.summary());
        assertEquals(256L * 825L, report.totalHeightmapSamples());
        assertEquals(256L * 65536L, report.totalBlocks());
        assertEquals(0L, report.heightmapBitMismatches(),
                "heightmap must be 0-ULP bit-exact in fp64: " + report.summary());
        assertEquals(0L, report.blockMismatches(),
                "blocks must have 0 mismatches in fp64: " + report.summary());
        assertTrue(report.isBitExact());
    }

    @Test
    void vkOverworldParityAmplified64Chunks() {
        ParityReport report = Mc1122NoiseParity.verifyVulkan(
                8675309000000001L, 64, Settings.vanillaAmplified());
        assertNotNull(report, "Vulkan device present but verifyVulkan returned null");
        System.out.println(report.summary());
        assertEquals(0L, report.heightmapBitMismatches(),
                "amplified heightmap must be 0-ULP bit-exact in fp64: " + report.summary());
        assertEquals(0L, report.blockMismatches(),
                "amplified blocks must have 0 mismatches in fp64: " + report.summary());
        assertTrue(report.isBitExact());
    }
}
