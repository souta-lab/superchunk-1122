package dev.superchunk.gpu;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.config.SuperChunkConfig;
import dev.superchunk.worldgen.FastChunkBuilder;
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
import net.minecraft.world.gen.NoiseGeneratorOctaves;
import net.minecraft.world.storage.WorldInfo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.Properties;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Live-OpenCL parity for the production bridge {@link NetherEndGpuTerrain}
 * (Phase 2C): the mixin-facing entry points must reproduce vanilla
 * {@code ChunkGeneratorHell.prepareHeights} / {@code ChunkGeneratorEnd.setBlocksInChunk}
 * bit-exactly (density buffer + primer), and must refuse generators whose
 * noise sources were replaced by subclasses. Skipped when no fp64 OpenCL
 * device is available.
 */
class NetherEndGpuTerrainLiveTest {
    private static final long SEED = -4172144997902289642L;
    private static final int CHUNKS = 32;
    @TempDir Path cache;

    @BeforeEach
    void initOpenCL() throws Exception {
        CLProgramCache.setCacheDir(cache);
        OpenCLBackend.init(new GpuConfig(true, FpMode.FP64,
                System.getProperty("superchunk.test.deviceFilter", ""), 32, 0, 8, 250, 64));
        if (Boolean.getBoolean("superchunk.test.requireOpenCL")) {
            assertTrue(OpenCLBackend.isAvailable(), "required fp64 OpenCL device unavailable");
        }
        assumeTrue(OpenCLBackend.isAvailable(), "no fp64 OpenCL device");
        Bootstrap.register();
        Field config = field(SuperChunkMod.class, "config");
        Properties enabled = new Properties();
        enabled.setProperty("gpu.enabled", "true");
        config.set(null, SuperChunkConfig.fromProperties(enabled));
    }

    @AfterEach
    void closeOpenCL() {
        NetherEndGpuTerrain.shutdown();
        OverworldGpuTerrain.shutdown();
        OpenCLBackend.shutdown();
        CLProgramCache.setCacheDir(Path.of("config", "superchunk-gpu-cache"));
    }

    @Test
    void hellBridgeMatchesVanillaPrimerAndBuffer() throws Exception {
        TestWorld world = new TestWorld();
        ChunkGeneratorHell nether = new ChunkGeneratorHell(world, false, SEED);
        Field bufferField = field(ChunkGeneratorHell.class, "buffer");
        int[] coords = coordinates();
        for (int c = 0; c < CHUNKS; c++) {
            int x = coords[c * 2], z = coords[c * 2 + 1];
            ChunkPrimer expected = new ChunkPrimer();
            ChunkPrimer actual = new ChunkPrimer();
            // Vanilla overwrites y=0..127 fully and leaves y=128..255 alone;
            // seed both halves so the bridge must match both behaviours.
            expected.setBlockState(3, 200, 7, Blocks.BEDROCK.getDefaultState());
            actual.setBlockState(3, 200, 7, Blocks.BEDROCK.getDefaultState());
            expected.setBlockState(3, 100, 7, Blocks.BEDROCK.getDefaultState());
            actual.setBlockState(3, 100, 7, Blocks.BEDROCK.getDefaultState());
            nether.prepareHeights(x, z, expected);
            double[] expectedDensity = ((double[]) bufferField.get(nether)).clone();
            assertTrue(NetherEndGpuTerrain.tryGenerateHell(nether, x, z, actual),
                    "Nether fell back to CPU at " + x + "," + z);
            assertDensityEquals(expectedDensity, (double[]) bufferField.get(nether),
                    "Nether " + x + "," + z);
            assertArrayEquals(FastChunkBuilder.primerData(expected), FastChunkBuilder.primerData(actual),
                    "Nether primer at " + x + "," + z);
        }
        NetherEndGpuTerrain.unload(world);
    }

    @Test
    void endBridgeMatchesVanillaPrimerAndBuffer() throws Exception {
        TestWorld world = new TestWorld();
        ChunkGeneratorEnd end = new ChunkGeneratorEnd(world, false, SEED, BlockPos.ORIGIN);
        Field bufferField = field(ChunkGeneratorEnd.class, "buffer");
        int[] coords = coordinates();
        for (int c = 0; c < CHUNKS; c++) {
            int x = coords[c * 2], z = coords[c * 2 + 1];
            ChunkPrimer expected = new ChunkPrimer();
            ChunkPrimer actual = new ChunkPrimer();
            expected.setBlockState(3, 200, 7, Blocks.BEDROCK.getDefaultState());
            actual.setBlockState(3, 200, 7, Blocks.BEDROCK.getDefaultState());
            expected.setBlockState(3, 100, 7, Blocks.BEDROCK.getDefaultState());
            actual.setBlockState(3, 100, 7, Blocks.BEDROCK.getDefaultState());
            end.setBlocksInChunk(x, z, expected);
            double[] expectedDensity = ((double[]) bufferField.get(end)).clone();
            assertTrue(NetherEndGpuTerrain.tryGenerateEnd(end, x, z, actual),
                    "End fell back to CPU at " + x + "," + z);
            assertDensityEquals(expectedDensity, (double[]) bufferField.get(end),
                    "End " + x + "," + z);
            assertArrayEquals(FastChunkBuilder.primerData(expected), FastChunkBuilder.primerData(actual),
                    "End primer at " + x + "," + z);
        }
        // A replaced noise source (subclass) must stay on the vanilla path.
        Field lower = field(ChunkGeneratorEnd.class, "lperlinNoise1");
        lower.set(end, new NoiseGeneratorOctaves(new Random(SEED), 16) { });
        assertFalse(NetherEndGpuTerrain.tryGenerateEnd(end, 0, 0, new ChunkPrimer()),
                "replacement noise subclass must run through vanilla");
        NetherEndGpuTerrain.unload(world);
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
        int[] fixed = {0, 0, -3, 7, -64, 0, 65, 0, 100_037, -250_501, -1_875_000, 1_874_999};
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
