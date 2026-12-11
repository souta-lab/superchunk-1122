package dev.superchunk.worldgen;

import net.minecraft.block.BlockStone;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import net.minecraft.world.gen.feature.WorldGenMinable;
import net.minecraft.world.storage.ISaveHandler;
import net.minecraft.world.storage.WorldInfo;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Bit-exact verification of {@link MinableRuns} against a real vanilla
 * {@link WorldGenMinable}: identical block states and heightmaps over the
 * touched chunks, and an identical random-draw sequence afterwards.
 */
class MinableRunsTest {

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    // ---- run() interval math ------------------------------------------------

    @Test
    void runMatchesBruteForceSphereTest() {
        Random rand = new Random(0x5EED_1212L);
        for (int iter = 0; iter < 200_000; iter++) {
            double s = rand.nextDouble();
            double c = -20.0 + rand.nextDouble() * 340.0;
            double r = 0.05 + rand.nextDouble() * 24.0;
            int min = (int) Math.floor(c - r) - 2;
            int max = (int) Math.ceil(c + r) + 2;
            long run = MinableRuns.run(s, c, r, min, max);
            int expLo = max + 1;
            int expHi = max;
            for (int k = min; k <= max; k++) {
                if (MinableRuns.inside(s, k, c, r)) {
                    if (expLo > max) {
                        expLo = k;
                    }
                    expHi = k;
                }
            }
            assertEquals(expLo, MinableRuns.lo(run), "lo iter=" + iter + " s=" + s + " c=" + c + " r=" + r);
            assertEquals(expHi, MinableRuns.hi(run), "hi iter=" + iter + " s=" + s + " c=" + c + " r=" + r);
        }
    }

    // ---- fake world ----------------------------------------------------------

    private static final class StubSaveHandler implements ISaveHandler {
        @Override public WorldInfo loadWorldInfo() { return null; }
        @Override public void checkSessionLock() { }
        @Override public net.minecraft.world.chunk.storage.IChunkLoader getChunkLoader(
                net.minecraft.world.WorldProvider provider) { return null; }
        @Override public void saveWorldInfoWithPlayer(WorldInfo info, net.minecraft.nbt.NBTTagCompound nbt) { }
        @Override public void saveWorldInfo(WorldInfo info) { }
        @Override public net.minecraft.world.storage.IPlayerFileData getPlayerNBTManager() { return null; }
        @Override public void flush() { }
        @Override public File getWorldDirectory() { return new File("build/tmp/minable-test"); }
        @Override public File getMapFileFromName(String name) { return null; }
        @Override public net.minecraft.world.gen.structure.template.TemplateManager getStructureTemplateManager() {
            return null;
        }
    }

    private static final class TestWorld extends World {
        final Map<Long, Chunk> chunks = new HashMap<>();
        private final IChunkProvider provider = new IChunkProvider() {
            @Override public Chunk getLoadedChunk(int x, int z) { return chunks.get(key(x, z)); }
            @Override public Chunk provideChunk(int x, int z) {
                return chunks.computeIfAbsent(key(x, z), k -> new Chunk(TestWorld.this, x, z));
            }
            @Override public boolean tick() { return false; }
            @Override public String makeString() { return "MinableTest"; }
            @Override public boolean isChunkGeneratedAt(int x, int z) { return chunks.containsKey(key(x, z)); }
        };

        TestWorld(long seed) {
            super(new StubSaveHandler(),
                    new WorldInfo(new WorldSettings(seed, GameType.SURVIVAL, true, false, WorldType.DEFAULT), "minable-test"),
                    new WorldProviderSurface(), new Profiler(), false);
            // World.init() normally installs this; the stub installs it directly.
            this.chunkProvider = provider;
        }

        static long key(int x, int z) {
            return (long) x << 32 | (z & 0xFFFFFFFFL);
        }

        @Override protected IChunkProvider createChunkProvider() { return provider; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) {
            return chunks.containsKey(key(x, z));
        }

        Chunk chunkAt(int cx, int cz) {
            return chunks.computeIfAbsent(key(cx, cz), k -> new Chunk(this, cx, cz));
        }
    }

    /** Deterministic mixed terrain: stone variants, netherrack pockets, air above y=96 and in caves. */
    private static TestWorld filledWorld(long seed) {
        TestWorld world = new TestWorld(seed);
        IBlockState stone = Blocks.STONE.getDefaultState();
        IBlockState granite = stone.withProperty(BlockStone.VARIANT, BlockStone.EnumType.GRANITE);
        IBlockState diorite = stone.withProperty(BlockStone.VARIANT, BlockStone.EnumType.DIORITE);
        IBlockState andesite = stone.withProperty(BlockStone.VARIANT, BlockStone.EnumType.ANDESITE);
        IBlockState netherrack = Blocks.NETHERRACK.getDefaultState();
        IBlockState bedrock = Blocks.BEDROCK.getDefaultState();
        for (int cx = -2; cx <= 2; cx++) {
            for (int cz = -2; cz <= 2; cz++) {
                Chunk chunk = world.chunkAt(cx, cz);
                ExtendedBlockStorage[] storages = chunk.getBlockStorageArray();
                for (int section = 0; section < 6; section++) {
                    storages[section] = new ExtendedBlockStorage(section << 4, true);
                }
                for (int x = 0; x < 16; x++) {
                    for (int z = 0; z < 16; z++) {
                        for (int y = 0; y < 96; y++) {
                            int wx = (cx << 4) + x;
                            int wz = (cz << 4) + z;
                            int h = (wx * 7349 + wz * 911 + y * 37) & 0x3FF;
                            IBlockState state;
                            if (y == 0 && h % 3 != 0) {
                                state = bedrock;
                            } else if (h % 53 == 0) {
                                state = netherrack;
                            } else if (y > 40 && y < 48 && (wx * 31 + wz * 17 + y) % 61 == 0) {
                                continue; // cave pocket: leave air
                            } else {
                                state = switch (h % 7) {
                                    case 0 -> granite;
                                    case 1 -> diorite;
                                    case 2 -> andesite;
                                    default -> stone;
                                };
                            }
                            storages[y >> 4].set(x, y & 15, z, state);
                        }
                    }
                }
                chunk.generateSkylightMap();
            }
        }
        return world;
    }

    private static int[] heightMapOf(Chunk chunk, String name, String alias) throws Exception {
        Field f;
        try {
            f = Chunk.class.getDeclaredField(name);
        } catch (NoSuchFieldException e) {
            f = Chunk.class.getDeclaredField(alias);
        }
        f.setAccessible(true);
        return (int[]) f.get(chunk);
    }

    private static void assertWorldsIdentical(TestWorld expected, TestWorld actual, String label) throws Exception {
        assertEquals(expected.chunks.keySet(), actual.chunks.keySet(), label + " chunk set");
        for (Map.Entry<Long, Chunk> e : expected.chunks.entrySet()) {
            Chunk a = e.getValue();
            Chunk b = actual.chunks.get(e.getKey());
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    for (int y = 0; y < 256; y++) {
                        IBlockState sa = a.getBlockState(x, y, z);
                        IBlockState sb = b.getBlockState(x, y, z);
                        assertEquals(sa, sb, label + " block at chunk " + a.x + "," + a.z
                                + " local " + x + "," + y + "," + z);
                    }
                }
            }
            assertArrayEquals(heightMapOf(a, "heightMap", "field_76634_f"),
                    heightMapOf(b, "heightMap", "field_76634_f"), label + " heightMap chunk " + a.x + "," + a.z);
            assertArrayEquals(heightMapOf(a, "precipitationHeightMap", "field_76638_b"),
                    heightMapOf(b, "precipitationHeightMap", "field_76638_b"),
                    label + " precipitationHeightMap chunk " + a.x + "," + a.z);
        }
    }

    private static void assertGenerateMatches(WorldGenMinable vanilla, long seed, BlockPos pos, String label)
            throws Exception {
        TestWorld expectedWorld = filledWorld(99L);
        TestWorld actualWorld = filledWorld(99L);
        assertTrue(MinableRuns.applicable(vanilla, actualWorld), label + " fast path must apply");
        MinableRuns.Config config = MinableRuns.configOf(vanilla);
        assertNotNull(config, label + " config");

        Random expectedRand = new Random(seed);
        Random actualRand = new Random(seed);
        boolean expectedResult = vanilla.generate(expectedWorld, expectedRand, pos);
        boolean actualResult = MinableRuns.generate(actualWorld, actualRand, pos, config);
        assertEquals(expectedResult, actualResult, label + " result");
        // Random-draw parity: the streams must still be in lockstep.
        for (int i = 0; i < 8; i++) {
            assertEquals(expectedRand.nextLong(), actualRand.nextLong(), label + " rng draw " + i);
        }
        assertWorldsIdentical(expectedWorld, actualWorld, label);
    }

    @Test
    void matchesVanillaAcrossVanillaVeinSizes() throws Exception {
        IBlockState coal = Blocks.COAL_ORE.getDefaultState();
        IBlockState iron = Blocks.IRON_ORE.getDefaultState();
        IBlockState diamond = Blocks.DIAMOND_ORE.getDefaultState();
        // (ore, size) pairs as constructed by vanilla generators/decorators
        // (census of BiomeDecorator/ChunkGeneratorSettings defaults).
        Object[][] cases = {
                {coal, 17}, {iron, 9}, {diamond, 8},
                {Blocks.DIRT.getDefaultState(), 33}, {Blocks.GRAVEL.getDefaultState(), 33},
                {Blocks.EMERALD_ORE.getDefaultState(), 1},
        };
        BlockPos[] positions = {
                new BlockPos(0, 32, 0), new BlockPos(0, 5, 0), new BlockPos(3, 64, 11),
                new BlockPos(-16, 40, -16), new BlockPos(8, 90, 8),
        };
        long seed = 777L;
        for (Object[] c : cases) {
            for (BlockPos pos : positions) {
                seed += 131;
                assertGenerateMatches(new WorldGenMinable((IBlockState) c[0], (Integer) c[1]),
                        seed, pos, "size=" + c[1] + " pos=" + pos);
            }
        }
    }

    @Test
    void matchesVanillaNearBuildHeightAndWithLightEmittingOre() throws Exception {
        // Veins reaching past y=255 exercise the verbatim fallback for
        // out-of-build-height blocks; a light-emitting ore exercises the
        // checkLight fallback. Both must stay bit-exact.
        assertGenerateMatches(new WorldGenMinable(Blocks.IRON_ORE.getDefaultState(), 20),
                4242L, new BlockPos(0, 252, 0), "high vein");
        assertGenerateMatches(new WorldGenMinable(Blocks.GLOWSTONE.getDefaultState(), 10),
                5151L, new BlockPos(0, 40, 0), "glowstone ore");
    }

    @Test
    void matchesVanillaWithCustomPredicate() throws Exception {
        // Netherrack-targeting predicate, exactly the ChunkGeneratorHell
        // quartz/magma shape: pockets of netherrack in the fill are the only
        // writable blocks.
        WorldGenMinable gen = new WorldGenMinable(Blocks.QUARTZ_ORE.getDefaultState(), 14,
                net.minecraft.block.state.pattern.BlockMatcher.forBlock(Blocks.NETHERRACK));
        assertGenerateMatches(gen, 987654321L, new BlockPos(0, 48, 0), "netherrack predicate");
        assertGenerateMatches(gen, 123456789L, new BlockPos(-8, 20, 24), "netherrack predicate 2");
    }
}
