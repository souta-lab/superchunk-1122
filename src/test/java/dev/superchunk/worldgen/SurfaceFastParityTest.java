package dev.superchunk.worldgen;

import dev.superchunk.worldgen.detailsimpl.surface.SurfaceGradientFast;
import dev.superchunk.worldgen.detailsimpl.surface.SurfaceMemoScope;
import dev.superchunk.worldgen.detailsimpl.surface.SurfaceSystemFast;
import net.minecraft.block.BlockStone;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.ISaveHandler;
import net.minecraft.world.storage.WorldInfo;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Bit-exact parity and wiring contract tests for §6-29 deep-surface cluster
 * ({@code MixinSurfaceGradientRandom} + {@code MixinSurfaceSystemFast}, q-superchunk-port-0297).
 */
class SurfaceFastParityTest {

    private static final long LCG_MULT = 0x5DEECE66DL;
    private static final long LCG_ADD = 0xBL;
    private static final long LCG_MASK = (1L << 48) - 1;
    // Modular inverse of 0x5DEECE66DL mod 2^48.
    private static final long LCG_INV_MULT = 0xDFE05BCB1365L;

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @Test
    void fastRandomNextInt5AndSkipMatchJavaRandomBitExactly() throws Exception {
        long[] seeds = {0L, 1L, -1L, 42L, 0xCAFE_BABE_1234L, 2121213L, Long.MAX_VALUE, Long.MIN_VALUE};
        int[] skipCounts = {0, 1, 2, 5, 17, 251, 256, 1024};

        for (long seed : seeds) {
            Random ref = new Random(seed);
            FastRandom fast = new FastRandom(seed);
            for (int i = 0; i < 500; i++) {
                assertEquals(ref.nextInt(5), fast.nextInt5(), "nextInt5 mismatch at seed=" + seed + " i=" + i);
            }
            assertEquals(ref.nextLong(), fast.nextLong(), "post-nextInt5 state mismatch at seed=" + seed);

            for (int n : skipCounts) {
                Random refSkip = new Random(seed ^ (n * 31L));
                FastRandom fastSkip = new FastRandom(seed ^ (n * 31L));
                for (int i = 0; i < n; i++) {
                    refSkip.nextInt(5);
                }
                fastSkip.skipNextInt5(n);
                assertEquals(refSkip.nextLong(), fastSkip.nextLong(),
                        "post-skipNextInt5(" + n + ") state mismatch at seed=" + seed);
                assertEquals(refSkip.nextInt(5), fastSkip.nextInt5());
            }
        }

        // Explicitly exercise the rejection-sampling boundary bits = 2147483644..2147483647.
        // Note: use an array (not `for (int b = 2147483644; b <= Integer.MAX_VALUE; b++)`, which overflows!).
        int[] boundaryBits = {2147483644, 2147483645, 2147483646, 2147483647};
        for (int targetBits : boundaryBits) {
            long nextState = ((long) targetBits) << 17;
            long prevState = ((nextState - LCG_ADD) * LCG_INV_MULT) & LCG_MASK;
            long userSeed = prevState ^ LCG_MULT;

            Random ref1 = new Random(userSeed);
            FastRandom fast1 = new FastRandom(userSeed);
            assertEquals(ref1.nextInt(5), fast1.nextInt5(),
                    "boundary nextInt5 mismatch for targetBits=" + targetBits);
            assertEquals(ref1.nextLong(), fast1.nextLong(),
                    "boundary post-nextInt5 state mismatch for targetBits=" + targetBits);

            Random ref2 = new Random(userSeed);
            FastRandom fast2 = new FastRandom(userSeed);
            ref2.nextInt(5);
            fast2.skipNextInt5(1);
            assertEquals(ref2.nextLong(), fast2.nextLong(),
                    "boundary post-skipNextInt5 state mismatch for targetBits=" + targetBits);
        }
    }

    @Test
    void surfaceGradientDirectMatchesVanillaBiomeGenerateBiomeTerrainBitExactly() {
        World world = createStubWorld(63);
        Biome[] biomes = {
                Biomes.PLAINS,
                Biomes.DESERT,
                Biomes.OCEAN,
                Biomes.FROZEN_OCEAN,
                Biomes.ICE_PLAINS,
                Biomes.EXTREME_HILLS,
                Biomes.MUTATED_EXTREME_HILLS,
                Biomes.SWAMPLAND,
                Biomes.REDWOOD_TAIGA,
                Biomes.MUTATED_SAVANNA,
                Biomes.BEACH,
                Biomes.STONE_BEACH
        };
        double[] noises = {-5.0, -1.5, -0.5, 0.0, 0.75, 2.0, 4.5};
        IBlockState stone = Blocks.STONE.getDefaultState();
        IBlockState granite = Blocks.STONE.getDefaultState().withProperty(BlockStone.VARIANT, BlockStone.EnumType.GRANITE);
        IBlockState water = Blocks.WATER.getDefaultState();

        for (int bIdx = 0; bIdx < biomes.length; bIdx++) {
            Biome biome = biomes[bIdx];
            for (int nIdx = 0; nIdx < noises.length; nIdx++) {
                double noiseVal = noises[nIdx];
                long seed = 0x1234_5678L + bIdx * 101L + nIdx * 17L;

                // Test with both FastRandom and plain java.util.Random
                for (boolean useFastRand : new boolean[]{true, false}) {
                    ChunkPrimer primerRef = new ChunkPrimer();
                    ChunkPrimer primerFast = new ChunkPrimer();
                    int x = 32 + bIdx;
                    int z = -16 + nIdx;
                    // q-superchunk-port-0460: fill the column generateBiomeTerrain
                    // actually reads, i.e. primer (x & 15, z & 15). This test used
                    // to fill the transposed column, matching a transposed
                    // colBase bug in SurfaceGradientFast and masking it.
                    int px = x & 15;
                    int pz = z & 15;

                    // Populate a varied column: solid stone, cave pocket, granite, water above stone
                    int surfaceY = 48 + ((bIdx * 7 + nIdx * 5) % 35);
                    for (int y = 0; y <= surfaceY; y++) {
                        IBlockState s = (y == surfaceY - 12 && y > 10) ? granite : stone;
                        primerRef.setBlockState(px, y, pz, s);
                        primerFast.setBlockState(px, y, pz, s);
                    }
                    // Carve a cave pocket mid-column to exercise j = -1 reset
                    if (surfaceY > 30) {
                        for (int y = 20; y <= 24; y++) {
                            primerRef.setBlockState(px, y, pz, Blocks.AIR.getDefaultState());
                            primerFast.setBlockState(px, y, pz, Blocks.AIR.getDefaultState());
                        }
                    }
                    // Fill water up to sea level if surface is below sea level
                    for (int y = surfaceY + 1; y < 63; y++) {
                        primerRef.setBlockState(px, y, pz, water);
                        primerFast.setBlockState(px, y, pz, water);
                    }

                    Random randRef = new Random(seed);
                    Random randFast = useFastRand ? new FastRandom(seed) : new Random(seed);

                    biome.generateBiomeTerrain(world, randRef, primerRef, x, z, noiseVal);
                    boolean handled = SurfaceGradientFast.tryGenerateBiomeTerrain(
                            biome, world, randFast, primerFast, x, z, noiseVal);
                    assertTrue(handled, "SurfaceGradientFast must handle plain ChunkPrimer");

                    char[] dataRef = FastChunkBuilder.primerData(primerRef);
                    char[] dataFast = FastChunkBuilder.primerData(primerFast);
                    assertNotNull(dataRef);
                    assertNotNull(dataFast);
                    assertArrayEquals(dataRef, dataFast,
                            "Primer mismatch for biome=" + biome.getRegistryName()
                                    + " noise=" + noiseVal + " fastRand=" + useFastRand);
                    assertEquals(randRef.nextLong(), randFast.nextLong(),
                            "RNG state mismatch for biome=" + biome.getRegistryName()
                                    + " noise=" + noiseVal + " fastRand=" + useFastRand);
                }
            }
        }
    }

    @Test
    void surfaceSystemFastMatchesVanillaReplaceBiomeBlocksBitExactly() {
        World world = createStubWorld(63);
        Biome[] palette = {
                Biomes.PLAINS,
                Biomes.DESERT,
                Biomes.OCEAN,
                Biomes.SWAMPLAND,
                Biomes.EXTREME_HILLS,
                Biomes.MUTATED_SAVANNA,
                Biomes.REDWOOD_TAIGA,
                Biomes.MESA,
                Biomes.MESA_ROCK,
                Biomes.MUTATED_MESA
        };

        // Verify ClassValue classification of default vs overriding genTerrainBlocks
        assertTrue(SurfaceSystemFast.usesDefaultGenTerrainBlocks(Biomes.PLAINS));
        assertTrue(SurfaceSystemFast.usesDefaultGenTerrainBlocks(Biomes.DESERT));
        assertTrue(SurfaceSystemFast.usesDefaultGenTerrainBlocks(Biomes.OCEAN));
        assertFalse(SurfaceSystemFast.usesDefaultGenTerrainBlocks(Biomes.MESA));
        assertFalse(SurfaceSystemFast.usesDefaultGenTerrainBlocks(Biomes.SWAMPLAND));
        assertFalse(SurfaceSystemFast.usesDefaultGenTerrainBlocks(Biomes.EXTREME_HILLS));
        assertFalse(SurfaceSystemFast.usesDefaultGenTerrainBlocks(Biomes.MUTATED_SAVANNA));
        assertFalse(SurfaceSystemFast.usesDefaultGenTerrainBlocks(Biomes.REDWOOD_TAIGA));

        ChunkPrimer primerRef = new ChunkPrimer();
        ChunkPrimer primerFast = new ChunkPrimer();
        Biome[] biomesIn = new Biome[256];
        double[] depthBuffer = new double[256];
        Random setupRand = new Random(0xBEEF_0297L);
        IBlockState stone = Blocks.STONE.getDefaultState();
        IBlockState water = Blocks.WATER.getDefaultState();

        for (int i = 0; i < 16; i++) {
            for (int j = 0; j < 16; j++) {
                int idx = j + i * 16;
                biomesIn[idx] = palette[(i * 3 + j * 5) % palette.length];
                depthBuffer[idx] = (setupRand.nextDouble() - 0.4) * 6.0;
                int topY = 50 + setupRand.nextInt(35);
                for (int y = 0; y <= topY; y++) {
                    primerRef.setBlockState(j, y, i, stone);
                    primerFast.setBlockState(j, y, i, stone);
                }
                for (int y = topY + 1; y < 63; y++) {
                    primerRef.setBlockState(j, y, i, water);
                    primerFast.setBlockState(j, y, i, water);
                }
            }
        }

        int chunkX = 7;
        int chunkZ = -11;
        long seed = (long) chunkX * 341873128712L + (long) chunkZ * 132897987541L;
        Random randRef = new Random(seed);
        FastRandom randFast = new FastRandom(seed);

        // Vanilla replaceBiomeBlocks loop
        for (int i = 0; i < 16; ++i) {
            for (int j = 0; j < 16; ++j) {
                Biome biome = biomesIn[j + i * 16];
                biome.genTerrainBlocks(world, randRef, primerRef, chunkX * 16 + i, chunkZ * 16 + j, depthBuffer[j + i * 16]);
            }
        }

        int genBefore = SurfaceMemoScope.directWriteGen();
        SurfaceSystemFast.replaceColumnsDirect(
                world, randFast, primerFast, FastChunkBuilder.primerData(primerFast),
                biomesIn, depthBuffer, chunkX, chunkZ);
        int genAfter = SurfaceMemoScope.directWriteGen();

        assertNotEquals(genBefore, genAfter, "Direct primer writes must advance SurfaceMemoScope.directWriteGen");
        assertArrayEquals(FastChunkBuilder.primerData(primerRef), FastChunkBuilder.primerData(primerFast),
                "Full 16x16 mixed-biome surface pass must be bit-identical to vanilla");
        assertEquals(randRef.nextLong(), randFast.nextLong(),
                "Post-chunk RNG state must be bit-identical to vanilla");
    }

    @Test
    void surfaceMixinsRegisteredWithDualSrgSpellingsAndNoWrapMethod() throws IOException {
        String json = new String(readClasspathBytes("/mixins.superchunk.json"), StandardCharsets.UTF_8);
        assertTrue(json.contains("\"worldgen.MixinSurfaceGradientRandom\""),
                "mixins.superchunk.json must register worldgen.MixinSurfaceGradientRandom");
        assertTrue(json.contains("\"worldgen.MixinSurfaceSystemFast\""),
                "mixins.superchunk.json must register worldgen.MixinSurfaceSystemFast");

        String refmap = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("build/generated/mixin/mixins.superchunk.refmap.json")), StandardCharsets.UTF_8);

        String gradPool = classPool("dev.superchunk.mixin.worldgen.MixinSurfaceGradientRandom");
        assertTrue(gradPool.contains("generateBiomeTerrain"),
                "MixinSurfaceGradientRandom must include MCP method spelling");
        assertTrue(gradPool.contains("func_180628_b") || refmap.contains("func_180628_b"),
                "MixinSurfaceGradientRandom must map to verified SRG spelling func_180628_b (class or refmap)");
        assertFalse(gradPool.contains("WrapMethod"),
                "MixinSurfaceGradientRandom must not use @WrapMethod (silent death on Cleanroom 1.12.2)");

        String sysPool = classPool("dev.superchunk.mixin.worldgen.MixinSurfaceSystemFast");
        assertTrue(sysPool.contains("replaceBiomeBlocks"),
                "MixinSurfaceSystemFast must include MCP method spelling");
        assertTrue(sysPool.contains("func_185977_a") || refmap.contains("func_185977_a"),
                "MixinSurfaceSystemFast must map to verified SRG spelling func_185977_a (class or refmap)");
        assertFalse(sysPool.contains("func_180771_a"),
                "MixinSurfaceSystemFast must not use stale wrong SRG spelling func_180771_a");
        assertFalse(sysPool.contains("WrapMethod"),
                "MixinSurfaceSystemFast must not use @WrapMethod (silent death on Cleanroom 1.12.2)");

        String pluginPool = classPool("dev.superchunk.SuperChunkMixinPlugin");
        assertTrue(pluginPool.contains("dev.superchunk.mixin.worldgen.MixinSurfaceGradientRandom"),
                "SuperChunkMixinPlugin must explicitly stand down MixinSurfaceGradientRandom for UniversalTweaks");
        assertTrue(pluginPool.contains("dev.superchunk.mixin.worldgen.MixinSurfaceSystemFast"),
                "SuperChunkMixinPlugin must explicitly stand down MixinSurfaceSystemFast for UniversalTweaks");

        assertFalse(dev.superchunk.SuperChunkMixinPlugin.shouldStandDownSurfaceFast(false, false, false),
                "Surface fast-path must stay active when UT/CubicChunks/OTG are absent");
        assertTrue(dev.superchunk.SuperChunkMixinPlugin.shouldStandDownSurfaceFast(true, false, false),
                "Surface fast-path must stand down for UniversalTweaks");
        assertTrue(dev.superchunk.SuperChunkMixinPlugin.shouldStandDownSurfaceFast(false, true, false),
                "Surface fast-path must stand down for CubicChunks");
        assertTrue(dev.superchunk.SuperChunkMixinPlugin.shouldStandDownSurfaceFast(false, false, true),
                "Surface fast-path must stand down for OpenTerrainGenerator");
    }

    private static World createStubWorld(int seaLevel) {
        WorldSettings settings = new WorldSettings(12345L, GameType.SURVIVAL, true, false, WorldType.DEFAULT);
        WorldInfo info = new WorldInfo(settings, "surface-parity-test");
        WorldProviderSurface provider = new WorldProviderSurface();
        World world = new World((ISaveHandler) null, info, provider, new Profiler(), false) {
            @Override
            protected IChunkProvider createChunkProvider() {
                return null;
            }

            @Override
            protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) {
                return false;
            }
        };
        provider.setWorld(world);
        world.setSeaLevel(seaLevel);
        return world;
    }

    private static String classPool(String className) throws IOException {
        return new String(readClasspathBytes("/" + className.replace('.', '/') + ".class"),
                StandardCharsets.ISO_8859_1);
    }

    private static byte[] readClasspathBytes(String resourcePath) throws IOException {
        try (InputStream in = SurfaceFastParityTest.class.getResourceAsStream(resourcePath)) {
            assertNotNull(in, "Missing test classpath resource: " + resourcePath);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }
}
