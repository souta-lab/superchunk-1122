package dev.superchunk.gpu;

import dev.superchunk.gpu.Mc1122OverworldParams.OctaveTables;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.gen.ChunkGeneratorEnd;
import net.minecraft.world.storage.WorldInfo;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Bit-exact fp64 parity of the Vulkan-compute Nether/End kernels (GLSL
 * ports of {@code mc1122_nether_end}, q-superchunk-port-0236) against the
 * Java CPU twin in {@link NetherEndGpuBatcher#runOnCpu} — the oracle
 * restored from {@code 62bb5a5}, itself gated against the vanilla
 * generators by {@link NetherEndCpuReferenceTest}. Densities must match
 * bit-for-bit (raw long bits) and primers exactly, for both dimensions.
 *
 * <p>Skips when no shaderFloat64 Vulkan device is present, unless
 * {@code -Dsuperchunk.test.requireVulkan=true} turns the skip into a
 * failure (same pattern as {@link VkOverworldParityTest}).
 */
class VkNetherEndParityTest {
    private static final long SEED = -4172144997902289642L;
    private static final int CHUNKS = 16;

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
        Bootstrap.register();
    }

    @AfterAll
    static void shutdownBackend() {
        VkComputeBackend.shutdown();
    }

    @Test
    void vkNetherParity() {
        int[] coords = coordinates();
        try (NetherEndGpuBatcher batcher = new NetherEndGpuBatcher(OctaveTables.fromWorldSeed(SEED))) {
            assertTrue(batcher.isGpuReady(), "batcher must be GPU-ready on a live fp64 device");
            double[] bias = NetherEndGpuTerrain.netherBias();
            NetherEndGpuBatcher.BatchResult gpu = batcher.tryGenerateGpuBatch(
                    coords, false, bias, 33, (char) 0x0101, (char) 0x0202, (char) 0xFFFF);
            assertNotNull(gpu, "GPU batch must not fall back on a live fp64 device");
            assertTrue(gpu.usedGpu());
            NetherEndGpuBatcher.BatchResult cpu = batcher.runOnCpu(
                    coords, false, bias, 33, (char) 0x0101, (char) 0x0202, (char) 0xFFFF,
                    System.nanoTime());
            assertDensityBitExact(cpu.densities(), gpu.densities(), "Nether");
            assertArrayEquals(cpu.primers(), gpu.primers(), "Nether primers must match exactly");
            System.out.println("Nether VK parity: " + gpu.densities().length
                    + " densities bit-exact, " + gpu.primers().length + " primers exact");
        }
    }

    @Test
    void vkEndParity() throws Exception {
        int[] coords = coordinates();
        double[] bias = endBias(coords);
        try (NetherEndGpuBatcher batcher = new NetherEndGpuBatcher(OctaveTables.fromWorldSeed(SEED))) {
            assertTrue(batcher.isGpuReady(), "batcher must be GPU-ready on a live fp64 device");
            NetherEndGpuBatcher.BatchResult gpu = batcher.tryGenerateGpuBatch(
                    coords, true, bias, 0, (char) 0x0303, (char) 0, (char) 0x0404);
            assertNotNull(gpu, "GPU batch must not fall back on a live fp64 device");
            assertTrue(gpu.usedGpu());
            NetherEndGpuBatcher.BatchResult cpu = batcher.runOnCpu(
                    coords, true, bias, 0, (char) 0x0303, (char) 0, (char) 0x0404,
                    System.nanoTime());
            assertDensityBitExact(cpu.densities(), gpu.densities(), "End");
            assertArrayEquals(cpu.primers(), gpu.primers(), "End primers must match exactly");
            System.out.println("End VK parity: " + gpu.densities().length
                    + " densities bit-exact, " + gpu.primers().length + " primers exact");
        }
    }

    /** Island heights through the live vanilla generator, as the bridge computes them. */
    private static double[] endBias(int[] coords) throws Exception {
        TestWorld world = new TestWorld();
        ChunkGeneratorEnd end = new ChunkGeneratorEnd(world, false, SEED, BlockPos.ORIGIN);
        Method island = ChunkGeneratorEnd.class.getDeclaredMethod(
                "getIslandHeightValue", int.class, int.class, int.class, int.class);
        island.setAccessible(true);
        double[] bias = new double[CHUNKS * 9];
        for (int c = 0; c < CHUNKS; c++) {
            int x = coords[c * 2], z = coords[c * 2 + 1];
            for (int gx = 0; gx < 3; gx++) {
                for (int gz = 0; gz < 3; gz++) {
                    bias[c * 9 + gx * 3 + gz] = (float) island.invoke(end, x, z, gx, gz);
                }
            }
        }
        return bias;
    }

    private static void assertDensityBitExact(double[] expected, double[] actual, String label) {
        assertEquals(expected.length, actual.length, label + " density length");
        long mismatches = 0;
        int first = -1;
        for (int i = 0; i < expected.length; i++) {
            if (Double.doubleToRawLongBits(expected[i]) != Double.doubleToRawLongBits(actual[i])) {
                mismatches++;
                if (first < 0) {
                    first = i;
                }
            }
        }
        assertEquals(0L, mismatches, label + " densities must be 0-ULP bit-exact"
                + (first >= 0 ? " (first mismatch at " + first + ": want "
                + expected[first] + " got " + actual[first] + ")" : ""));
    }

    private static int[] coordinates() {
        Random random = new Random(1122);
        int[] coords = new int[CHUNKS * 2];
        int[] fixed = {0, 0, -3, 7, -64, 0, 65, 0, 100_037, -250_501};
        System.arraycopy(fixed, 0, coords, 0, fixed.length);
        for (int i = fixed.length; i < coords.length; i++) {
            coords[i] = random.nextInt(-2048, 2048);
        }
        return coords;
    }

    private static final class TestWorld extends World {
        TestWorld() {
            super(null, new WorldInfo(new WorldSettings(SEED, GameType.SURVIVAL, false, false,
                    WorldType.DEFAULT), "SuperChunk parity"), new WorldProviderSurface(),
                    new Profiler(), false);
            provider.setWorld(this);
        }

        @Override
        protected IChunkProvider createChunkProvider() {
            return null;
        }

        @Override
        protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) {
            return false;
        }
    }
}
