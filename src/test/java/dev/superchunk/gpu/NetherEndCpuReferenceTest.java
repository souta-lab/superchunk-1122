package dev.superchunk.gpu;

import dev.superchunk.gpu.Mc1122OverworldParams.OctaveTables;
import dev.superchunk.worldgen.FastChunkBuilder;
import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.gen.ChunkGeneratorEnd;
import net.minecraft.world.gen.ChunkGeneratorHell;
import net.minecraft.world.storage.WorldInfo;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Random;

import static dev.superchunk.gpu.Mc1122OverworldParams.PRIMER_SIZE;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Parity of the {@link NetherEndGpuBatcher} CPU reference path (the Java
 * translation of the {@code mc1122_nether_end} kernels) against the vanilla
 * 1.12.2 generators: density grids must be bit-exact and primer arrays fully
 * equal. Runs without an OpenCL device, so it also guards the kernel
 * translation itself in GPU-less environments.
 */
class NetherEndCpuReferenceTest {
    private static final long SEED = -4172144997902289642L;
    private static final int CHUNKS = 16;

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @Test
    void netherCpuReferenceMatchesVanilla() throws Exception {
        TestWorld world = new TestWorld();
        ChunkGeneratorHell nether = new ChunkGeneratorHell(world, false, SEED);
        Field bufferField = field(ChunkGeneratorHell.class, "buffer");
        char solid = (char) Block.BLOCK_STATE_IDS.get(Blocks.NETHERRACK.getDefaultState());
        char fluid = (char) Block.BLOCK_STATE_IDS.get(Blocks.LAVA.getDefaultState());
        int lavaLevel = world.getSeaLevel() / 2 + 1;
        int[] coords = coordinates();
        double[][] wantedDensity = new double[CHUNKS][];
        char[][] wantedBlocks = new char[CHUNKS][];
        for (int c = 0; c < CHUNKS; c++) {
            ChunkPrimer primer = new ChunkPrimer();
            nether.prepareHeights(coords[c * 2], coords[c * 2 + 1], primer);
            wantedDensity[c] = ((double[]) bufferField.get(nether)).clone();
            wantedBlocks[c] = FastChunkBuilder.primerData(primer).clone();
        }
        try (NetherEndGpuBatcher batcher = new NetherEndGpuBatcher(OctaveTables.fromWorldSeed(SEED))) {
            assertFalse(batcher.isGpuReady(), "CPU reference test must not need a GPU batcher");
            char empty = (char) Block.BLOCK_STATE_IDS.get(null);
            NetherEndGpuBatcher.BatchResult result = batcher.runOnCpu(coords, false,
                    NetherEndGpuTerrain.netherBias(), lavaLevel, solid, fluid, empty,
                    System.nanoTime());
            assertFalse(result.usedGpu());
            int densitySize = result.densitySize();
            for (int c = 0; c < CHUNKS; c++) {
                double[] got = new double[densitySize];
                System.arraycopy(result.densities(), c * densitySize, got, 0, densitySize);
                assertDensityEquals(wantedDensity[c], got, "Nether chunk " + c);
                char[] gotBlocks = new char[PRIMER_SIZE];
                System.arraycopy(result.primers(), c * PRIMER_SIZE, gotBlocks, 0, PRIMER_SIZE);
                assertArrayEquals(wantedBlocks[c], gotBlocks, "Nether primer at chunk " + c);
            }
        }
    }

    @Test
    void endCpuReferenceMatchesVanilla() throws Exception {
        TestWorld world = new TestWorld();
        ChunkGeneratorEnd end = new ChunkGeneratorEnd(world, false, SEED, BlockPos.ORIGIN);
        Field bufferField = field(ChunkGeneratorEnd.class, "buffer");
        Method island = ChunkGeneratorEnd.class.getDeclaredMethod(
                "getIslandHeightValue", int.class, int.class, int.class, int.class);
        island.setAccessible(true);
        char solid = (char) Block.BLOCK_STATE_IDS.get(Blocks.END_STONE.getDefaultState());
        char empty = (char) Block.BLOCK_STATE_IDS.get(Blocks.AIR.getDefaultState());
        int[] coords = coordinates();
        double[] bias = new double[CHUNKS * 9];
        double[][] wantedDensity = new double[CHUNKS][];
        char[][] wantedBlocks = new char[CHUNKS][];
        for (int c = 0; c < CHUNKS; c++) {
            int x = coords[c * 2], z = coords[c * 2 + 1];
            ChunkPrimer primer = new ChunkPrimer();
            end.setBlocksInChunk(x, z, primer);
            wantedDensity[c] = ((double[]) bufferField.get(end)).clone();
            wantedBlocks[c] = FastChunkBuilder.primerData(primer).clone();
            for (int gx = 0; gx < 3; gx++) {
                for (int gz = 0; gz < 3; gz++) {
                    bias[c * 9 + gx * 3 + gz] = (float) island.invoke(end, x, z, gx, gz);
                }
            }
        }
        try (NetherEndGpuBatcher batcher = new NetherEndGpuBatcher(OctaveTables.fromWorldSeed(SEED))) {
            NetherEndGpuBatcher.BatchResult result = batcher.runOnCpu(coords, true,
                    bias, 0, solid, (char) 0, empty, System.nanoTime());
            assertFalse(result.usedGpu());
            int densitySize = result.densitySize();
            for (int c = 0; c < CHUNKS; c++) {
                double[] got = new double[densitySize];
                System.arraycopy(result.densities(), c * densitySize, got, 0, densitySize);
                assertDensityEquals(wantedDensity[c], got, "End chunk " + c);
                char[] gotBlocks = new char[PRIMER_SIZE];
                System.arraycopy(result.primers(), c * PRIMER_SIZE, gotBlocks, 0, PRIMER_SIZE);
                assertArrayEquals(wantedBlocks[c], gotBlocks, "End primer at chunk " + c);
            }
        }
    }

    /** The bridge must copy GPU results into y=0..127 only, leaving y=128..255 untouched. */
    @Test
    void applyPrimerPreservesUpperHalf() {
        char[] destination = new char[PRIMER_SIZE];
        char[] generated = new char[PRIMER_SIZE];
        for (int i = 0; i < PRIMER_SIZE; i++) {
            destination[i] = 7;
            generated[i] = 9;
        }
        NetherEndGpuTerrain.applyPrimer(generated, 0, destination);
        for (int i = 0; i < PRIMER_SIZE; i++) {
            assertEquals((i & 0xFF) < 128 ? 9 : 7, destination[i], "index " + i);
        }
    }

    private static void assertDensityEquals(double[] expected, double[] actual, String label) {
        assertEquals(expected.length, actual.length, label);
        for (int i = 0; i < expected.length; i++) {
            long want = Double.doubleToRawLongBits(expected[i]);
            long got = Double.doubleToRawLongBits(actual[i]);
            if (want != got) {
                assertEquals(want, got, label + " density index " + i);
            }
        }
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

    private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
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
