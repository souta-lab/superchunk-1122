package dev.superchunk.gpu;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.gpu.Mc1122OverworldParams.OctaveTables;
import dev.superchunk.gpu.Mc1122OverworldParams.Settings;
import dev.superchunk.worldgen.FastChunkBuilder;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.world.World;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import net.minecraft.world.gen.ChunkGeneratorSettings;
import net.minecraft.world.gen.NoiseGeneratorImproved;
import net.minecraft.world.gen.NoiseGeneratorOctaves;

import java.lang.reflect.Field;

import static dev.superchunk.gpu.Mc1122OverworldParams.BIOME_GRID_SIZE;
import static dev.superchunk.gpu.Mc1122OverworldParams.TOTAL_OCTAVES;

/** Owns one Overworld GPU batcher for the active generator. */
public final class OverworldGpuTerrain {

    private static ChunkGeneratorOverworld owner;
    private static World world;
    private static NoiseGeneratorOctaves depthSource;
    private static GpuTerrainBatcher batcher;
    private static boolean disabled;
    private static boolean dispatched;

    private OverworldGpuTerrain() {
    }

    public static boolean tryGenerate(ChunkGeneratorOverworld generator, int x, int z, ChunkPrimer primer) {
        if (!SuperChunkMod.config().gpuConfig().enabled() || !OpenCLBackend.isAvailable()
                || OpenCLBackend.isFp32() || generator.getClass() != ChunkGeneratorOverworld.class
                || primer.getClass() != ChunkPrimer.class) {
            return false;
        }
        return generate(generator, x, z, primer);
    }

    private static synchronized boolean generate(ChunkGeneratorOverworld generator, int x, int z, ChunkPrimer primer) {
        if (disabled || !OpenCLBackend.isAvailable()) return false;

        try {
            NoiseGeneratorOctaves depth = (NoiseGeneratorOctaves) Fields.DEPTH.get(generator);
            if (owner != generator || depthSource != depth) {
                close();
                world = (World) Fields.WORLD.get(generator);
                owner = generator;
                depthSource = depth;
                batcher = createBatcher(generator, depth);
            }
            if (batcher == null || !batcher.isGpuReady()) return false;

            char[] data = FastChunkBuilder.primerData(primer);
            if (data == null) return false;
            Biome[] biomes = (Biome[]) Fields.BIOMES.get(generator);
            float[] baseHeights = new float[BIOME_GRID_SIZE];
            float[] variations = new float[BIOME_GRID_SIZE];
            for (int i = 0; i < BIOME_GRID_SIZE; i++) {
                baseHeights[i] = biomes[i].getBaseHeight();
                variations[i] = biomes[i].getHeightVariation();
            }

            IBlockState ocean = (IBlockState) Fields.OCEAN.get(generator);
            int stoneId = Block.BLOCK_STATE_IDS.get(Blocks.STONE.getDefaultState());
            int oceanId = Block.BLOCK_STATE_IDS.get(ocean);
            if (stoneId <= 0 || stoneId > Character.MAX_VALUE || oceanId <= 0 || oceanId > Character.MAX_VALUE) {
                return false;
            }
            double[] heightMap = (double[]) Fields.HEIGHT_MAP.get(generator);
            GpuTerrainBatcher.BatchResult result = batcher.tryGenerateGpuBatch(
                    new int[]{x, z}, baseHeights, variations, (char) stoneId, (char) oceanId);
            if (result == null) return false;

            System.arraycopy(result.heightMaps(), 0, heightMap, 0, heightMap.length);
            applyPrimer(result.primers(), data);
            if (!dispatched) {
                dispatched = true;
                OpenCLBackend.LOGGER.info("Overworld fp64 OpenCL terrain generation active");
            }
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            close();
            disabled = true;
            OpenCLBackend.LOGGER.warn("Overworld GPU integration disabled for this server", e);
            return false;
        }
    }

    // Vanilla only writes stone and ocean. Keep any existing primer data in air positions.
    static void applyPrimer(char[] generated, char[] destination) {
        for (int i = 0; i < destination.length; i++) {
            if (generated[i] != 0) destination[i] = generated[i];
        }
    }

    private static GpuTerrainBatcher createBatcher(ChunkGeneratorOverworld generator, NoiseGeneratorOctaves depth)
            throws IllegalAccessException {
        ChunkGeneratorSettings s = (ChunkGeneratorSettings) Fields.SETTINGS.get(generator);
        if (s == null) return null;
        Settings settings = new Settings(s.coordinateScale, s.heightScale, s.upperLimitScale, s.lowerLimitScale,
                s.depthNoiseScaleX, s.depthNoiseScaleZ, s.mainNoiseScaleX, s.mainNoiseScaleY, s.mainNoiseScaleZ,
                s.baseSize, s.stretchY, s.biomeDepthWeight, s.biomeDepthOffSet, s.biomeScaleWeight, s.biomeScaleOffset,
                s.seaLevel, Fields.TERRAIN_TYPE.get(generator) == WorldType.AMPLIFIED);

        // Snapshot the actual noise sources after Forge's InitNoiseGensEvent.
        // A modded subclass can implement a different algorithm, so it stays on the CPU.
        OctaveTables tables = captureTables(
                (NoiseGeneratorOctaves) Fields.MIN.get(generator), (NoiseGeneratorOctaves) Fields.MAX.get(generator),
                (NoiseGeneratorOctaves) Fields.MAIN.get(generator), depth);
        return tables == null ? null : new GpuTerrainBatcher(tables, settings);
    }

    static OctaveTables captureTables(NoiseGeneratorOctaves min, NoiseGeneratorOctaves max,
                                     NoiseGeneratorOctaves main, NoiseGeneratorOctaves depth) throws IllegalAccessException {
        byte[] perms = new byte[TOTAL_OCTAVES * 256];
        double[] coords = new double[TOTAL_OCTAVES * 3];
        NoiseGeneratorOctaves[] sources = {min, max, main, depth};
        int[] counts = {16, 16, 8, 16};
        int slot = 0;
        for (int i = 0; i < sources.length; i++) {
            NoiseGeneratorOctaves source = sources[i];
            if (source == null || source.getClass() != NoiseGeneratorOctaves.class) return null;
            NoiseGeneratorImproved[] octaves = (NoiseGeneratorImproved[]) Fields.OCTAVES.get(source);
            if (octaves.length != counts[i]) return null;
            for (NoiseGeneratorImproved octave : octaves) {
                if (octave == null || octave.getClass() != NoiseGeneratorImproved.class) return null;
                int[] permutation = (int[]) Fields.PERMUTATIONS.get(octave);
                for (int j = 0; j < 256; j++) {
                    perms[slot * 256 + j] = (byte) permutation[j];
                }
                coords[slot * 3] = octave.xCoord;
                coords[slot * 3 + 1] = octave.yCoord;
                coords[slot * 3 + 2] = octave.zCoord;
                slot++;
            }
        }
        return new OctaveTables(perms, coords);
    }

    public static synchronized void unload(World unloaded) {
        if (world == unloaded) close();
    }

    public static synchronized void shutdown() {
        close();
        disabled = false;
    }

    private static void close() {
        if (batcher != null) batcher.close();
        batcher = null;
        owner = null;
        depthSource = null;
        dispatched = false;
        world = null;
    }

    private static final class Fields {
        private static final Field WORLD = overworld("world", "field_185995_n");
        private static final Field BIOMES = overworld("biomesForGeneration", "field_185981_C");
        private static final Field SETTINGS = overworld("settings", "field_186000_s");
        private static final Field TERRAIN_TYPE = overworld("terrainType", "field_185997_p");
        private static final Field HEIGHT_MAP = overworld("heightMap", "field_185998_q");
        private static final Field OCEAN = overworld("oceanBlock", "field_186001_t");
        private static final Field MIN = overworld("minLimitPerlinNoise", "field_185991_j");
        private static final Field MAX = overworld("maxLimitPerlinNoise", "field_185992_k");
        private static final Field MAIN = overworld("mainPerlinNoise", "field_185993_l");
        private static final Field DEPTH = overworld("depthNoise", "field_185984_c");
        private static final Field OCTAVES = findField(
                NoiseGeneratorOctaves.class, "generatorCollection", "field_76307_a");
        private static final Field PERMUTATIONS = findField(
                NoiseGeneratorImproved.class, "permutations", "field_76312_d");

        private static Field overworld(String mcp, String srg) {
            return findField(ChunkGeneratorOverworld.class, mcp, srg);
        }

        private static Field findField(Class<?> type, String mcp, String srg) {
            try {
                Field field;
                try {
                    field = type.getDeclaredField(mcp);
                } catch (NoSuchFieldException missingMcp) {
                    field = type.getDeclaredField(srg);
                }
                field.setAccessible(true);
                return field;
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Missing terrain field " + type.getName() + "." + mcp, e);
            }
        }
    }
}
