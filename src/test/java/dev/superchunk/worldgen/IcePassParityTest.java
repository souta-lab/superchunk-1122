package dev.superchunk.worldgen;

import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import net.minecraft.world.storage.ISaveHandler;
import net.minecraft.world.storage.WorldInfo;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Bit-exact verification of {@link IcePass} against the verbatim vanilla
 * ICE/snow loop of {@code ChunkGeneratorOverworld.populate}: identical block
 * states, heightmaps and precipitation heightmaps over the four touched
 * chunks, and stand-down when a target chunk is not loaded.
 */
class IcePassParityTest {

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    private static final class StubSaveHandler implements ISaveHandler {
        @Override public WorldInfo loadWorldInfo() { return null; }
        @Override public void checkSessionLock() { }
        @Override public net.minecraft.world.chunk.storage.IChunkLoader getChunkLoader(
                net.minecraft.world.WorldProvider provider) { return null; }
        @Override public void saveWorldInfoWithPlayer(WorldInfo info, net.minecraft.nbt.NBTTagCompound nbt) { }
        @Override public void saveWorldInfo(WorldInfo info) { }
        @Override public net.minecraft.world.storage.IPlayerFileData getPlayerNBTManager() { return null; }
        @Override public void flush() { }
        @Override public File getWorldDirectory() { return new File("build/tmp/icepass-test"); }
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
            @Override public String makeString() { return "IcePassTest"; }
            @Override public boolean isChunkGeneratedAt(int x, int z) { return chunks.containsKey(key(x, z)); }
        };

        TestWorld(long seed) {
            super(new StubSaveHandler(),
                    new WorldInfo(new WorldSettings(seed, GameType.SURVIVAL, true, false, WorldType.DEFAULT), "icepass-test"),
                    new WorldProviderSurface(), new Profiler(), false);
            this.chunkProvider = provider;
            // WorldProvider.canBlockFreeze/canSnowAt delegate back through
            // provider.world; the stub must install it explicitly.
            super.provider.setWorld(this);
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

    /** Cold-biome terrain over chunks (0,0),(1,0),(0,1),(1,1): stone to y=62,
     *  water surface at y=63 on some columns, raised dry stone on others. */
    private static TestWorld filledWorld() {
        TestWorld world = new TestWorld(7L);
        IBlockState stone = Blocks.STONE.getDefaultState();
        IBlockState water = Blocks.WATER.getDefaultState();
        byte icePlains = (byte) Biome.getIdForBiome(Biomes.ICE_PLAINS);
        for (int cx = 0; cx <= 1; cx++) {
            for (int cz = 0; cz <= 1; cz++) {
                Chunk chunk = world.chunkAt(cx, cz);
                Arrays.fill(chunk.getBiomeArray(), icePlains);
                ExtendedBlockStorage[] storages = chunk.getBlockStorageArray();
                for (int section = 0; section < 6; section++) {
                    storages[section] = new ExtendedBlockStorage(section << 4, true);
                }
                for (int x = 0; x < 16; x++) {
                    for (int z = 0; z < 16; z++) {
                        int wx = (cx << 4) + x;
                        int wz = (cz << 4) + z;
                        int top = ((wx * 31 + wz * 17) % 5 == 0) ? 70 : 62;
                        for (int y = 0; y <= top; y++) {
                            storages[y >> 4].set(x, y & 15, z, stone);
                        }
                        if (top == 62 && (wx + wz) % 3 != 0) {
                            storages[63 >> 4].set(x, 63 & 15, z, water);
                        }
                    }
                }
                chunk.generateSkylightMap();
            }
        }
        return world;
    }

    /** The verbatim vanilla ICE/snow loop (ChunkGeneratorOverworld.populate). */
    private static void vanillaIceLoop(World world, int x, int z) {
        BlockPos blockpos = new BlockPos(x * 16 + 8, 0, z * 16 + 8);
        for (int k2 = 0; k2 < 16; ++k2) {
            for (int j3 = 0; j3 < 16; ++j3) {
                BlockPos blockpos1 = world.getPrecipitationHeight(blockpos.add(k2, 0, j3));
                BlockPos blockpos2 = blockpos1.down();
                if (world.canBlockFreezeWater(blockpos2)) {
                    world.setBlockState(blockpos2, Blocks.ICE.getDefaultState(), 2);
                }
                if (world.canSnowAt(blockpos1, true)) {
                    world.setBlockState(blockpos1, Blocks.SNOW_LAYER.getDefaultState(), 2);
                }
            }
        }
    }

    private static int[] intArrayOf(Chunk chunk, String name, String alias) throws Exception {
        Field f;
        try {
            f = Chunk.class.getDeclaredField(name);
        } catch (NoSuchFieldException e) {
            f = Chunk.class.getDeclaredField(alias);
        }
        f.setAccessible(true);
        return (int[]) f.get(chunk);
    }

    @Test
    void icePassMatchesVanillaLoop() throws Exception {
        TestWorld expected = filledWorld();
        TestWorld actual = filledWorld();
        assertTrue(IcePass.applicable(actual), "fast path must apply");
        vanillaIceLoop(expected, 0, 0);
        assertTrue(IcePass.generate(actual, 0, 0), "all four chunks loaded");
        assertEquals(expected.chunks.keySet(), actual.chunks.keySet(), "chunk set");
        int ice = 0;
        int snow = 0;
        for (Map.Entry<Long, Chunk> e : expected.chunks.entrySet()) {
            Chunk a = e.getValue();
            Chunk b = actual.chunks.get(e.getKey());
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    for (int y = 0; y < 256; y++) {
                        IBlockState sa = a.getBlockState(x, y, z);
                        assertEquals(sa, b.getBlockState(x, y, z),
                                "block at chunk " + a.x + "," + a.z + " local " + x + "," + y + "," + z);
                        if (sa.getBlock() == Blocks.ICE) {
                            ice++;
                        } else if (sa.getBlock() == Blocks.SNOW_LAYER) {
                            snow++;
                        }
                    }
                }
            }
            assertArrayEquals(intArrayOf(a, "heightMap", "field_76634_f"),
                    intArrayOf(b, "heightMap", "field_76634_f"), "heightMap chunk " + a.x + "," + a.z);
            assertArrayEquals(intArrayOf(a, "precipitationHeightMap", "field_76638_b"),
                    intArrayOf(b, "precipitationHeightMap", "field_76638_b"),
                    "precipitationHeightMap chunk " + a.x + "," + a.z);
        }
        // The scenario must actually exercise both writes, and the ICE write
        // must suppress snow on the same column (ordering check).
        assertTrue(ice > 0, "scenario must place ice, got " + ice);
        assertTrue(snow > 0, "scenario must place snow, got " + snow);
    }

    @Test
    void icePassStandsDownWhenChunkMissing() {
        TestWorld world = filledWorld();
        world.chunks.remove(TestWorld.key(1, 1));
        assertFalse(IcePass.generate(world, 0, 0), "missing chunk must stand down");
    }
}
