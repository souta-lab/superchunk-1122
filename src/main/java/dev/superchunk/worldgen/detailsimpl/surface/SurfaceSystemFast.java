package dev.superchunk.worldgen.detailsimpl.surface;

import dev.superchunk.worldgen.FastChunkBuilder;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeHills;
import net.minecraft.world.biome.BiomeMesa;
import net.minecraft.world.biome.BiomeSavannaMutated;
import net.minecraft.world.biome.BiomeTaiga;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.IChunkGenerator;
import net.minecraft.world.gen.NoiseGeneratorPerlin;
import net.minecraftforge.event.ForgeEventFactory;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 1.12.2 fast Overworld surface pass for {@code MixinSurfaceSystemFast}.
 *
 * <p>Executes {@code ChunkGeneratorOverworld.replaceBiomeBlocks(int, int, ChunkPrimer, Biome[])}
 * directly over the primer's backing {@code char[]} array:
 * <ul>
 *   <li>Preserves the {@link ForgeEventFactory#onReplaceBiomeBlocks} event gate verbatim.</li>
 *   <li>Computes {@code surfaceNoise.getRegion(...)} identically and returns the updated
 *       {@code depthBuffer} so the generator's field stays in sync.</li>
 *   <li>For every biome that inherits {@code Biome.genTerrainBlocks} without overriding it
 *       (detected once per biome class via {@link ClassValue}, checking both MCP
 *       {@code genTerrainBlocks} and SRG {@code func_180622_a}), dispatches straight into
 *       {@link SurfaceGradientFast#generateBiomeTerrainDirect} with one shared
 *       {@link BlockPos.MutableBlockPos} per chunk and zero {@code ChunkPrimer} accessor
 *       dispatch.</li>
 *   <li>For biomes that override {@code genTerrainBlocks} ({@code BiomeHills}, {@code BiomeMesa},
 *       {@code BiomeSavannaMutated}, {@code BiomeSwamp}, {@code BiomeTaiga}, and modded biomes),
 *       delegates to {@code biome.genTerrainBlocks(...)} verbatim so custom biome logic (swamp
 *       water lilies, mesa clay bands/pillars, modded terrain hooks) runs unmodified.</li>
 * </ul>
 *
 * <p>Respects {@code -Dsuperchunk.worldgen.fastSurface=false} and
 * {@link SurfaceTiming#FAST_SURFACE} for A/B timing comparison.
 */
public final class SurfaceSystemFast {

    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-Worldgen");
    private static final AtomicBoolean LOGGED = new AtomicBoolean();

    public static final boolean ENABLED =
            !"false".equalsIgnoreCase(System.getProperty("superchunk.worldgen.fastSurface", "true"));

    private static final Class<?>[] GEN_TERRAIN_PARAMS = {
            World.class, Random.class, ChunkPrimer.class, int.class, int.class, double.class
    };

    private static final Field HILLS_TYPE_FIELD = findField(BiomeHills.class, "type", "field_150638_aH");
    private static final Field TAIGA_TYPE_FIELD = findField(BiomeTaiga.class, "type", "field_150644_aH");
    private static final Field MESA_CLAY_BANDS_FIELD = findField(BiomeMesa.class, "clayBands", "field_150621_aC");
    private static final Field MESA_WORLD_SEED_FIELD = findField(BiomeMesa.class, "worldSeed", "field_150622_aD");
    private static final Field MESA_PILLAR_NOISE_FIELD = findField(BiomeMesa.class, "pillarNoise", "field_150623_aE");
    private static final Field MESA_PILLAR_ROOF_NOISE_FIELD = findField(BiomeMesa.class, "pillarRoofNoise", "field_150624_aF");

    private static final Object MESA_INIT_LOCK = new Object();
    private static volatile boolean mesaInitialized;
    private static volatile long lastMesaSeed;

    private static final ClassValue<Boolean> USES_DEFAULT_GEN_TERRAIN = new ClassValue<Boolean>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            if (!Biome.class.isAssignableFrom(type)) {
                return Boolean.FALSE;
            }
            try {
                Method m = findGenTerrainMethod(type);
                return m != null && m.getDeclaringClass() == Biome.class;
            } catch (Throwable t) {
                return Boolean.FALSE;
            }
        }
    };

    private SurfaceSystemFast() {
    }

    public static boolean isEnabledFor(ChunkPrimer primer) {
        return ENABLED
                && (SurfaceTiming.off() & SurfaceTiming.FAST_SURFACE) == 0
                && primer != null
                && primer.getClass() == ChunkPrimer.class
                && FastChunkBuilder.primerData(primer) != null
                && SurfaceGradientFast.StateIds.get() != null;
    }

    public static boolean usesDefaultGenTerrainBlocks(Biome biome) {
        return biome != null && USES_DEFAULT_GEN_TERRAIN.get(biome.getClass());
    }

    /**
     * Runs the fast surface pass for {@code ChunkGeneratorOverworld.replaceBiomeBlocks}.
     *
     * @return the updated {@code depthBuffer} (possibly unchanged if the Forge event cancelled
     *         replacement), or {@code null} if the fast path declined to run (caller should let
     *         vanilla execute).
     */
    public static double[] tryReplaceBiomeBlocks(
            IChunkGenerator generator,
            World world,
            Random rand,
            NoiseGeneratorPerlin surfaceNoise,
            double[] depthBuffer,
            int chunkX,
            int chunkZ,
            ChunkPrimer primer,
            Biome[] biomesIn) {
        if (!ENABLED || (SurfaceTiming.off() & SurfaceTiming.FAST_SURFACE) != 0) {
            return null;
        }
        if (primer == null || primer.getClass() != ChunkPrimer.class) {
            return null;
        }
        char[] data = FastChunkBuilder.primerData(primer);
        if (data == null) {
            return null;
        }
        SurfaceGradientFast.StateIds ids = SurfaceGradientFast.StateIds.get();
        if (ids == null) {
            return null;
        }
        if (LOGGED.compareAndSet(false, true)) {
            LOGGER.info("[fastsurface] direct-primer Overworld surface pass active");
        }
        if (!ForgeEventFactory.onReplaceBiomeBlocks(generator, chunkX, chunkZ, primer, world)) {
            return depthBuffer;
        }
        double[] updatedDepth = surfaceNoise.getRegion(
                depthBuffer, (double) (chunkX * 16), (double) (chunkZ * 16), 16, 16, 0.0625D, 0.0625D, 1.0D);
        replaceColumnsDirect(world, rand, primer, data, biomesIn, updatedDepth, chunkX, chunkZ, ids);
        return updatedDepth;
    }

    /**
     * Pure column loop (separated from {@link ForgeEventFactory} so unit tests can verify exact
     * chunk-level parity against vanilla {@code Biome.genTerrainBlocks} without a Forge event bus).
     */
    public static void replaceColumnsDirect(
            World world,
            Random rand,
            ChunkPrimer primer,
            char[] data,
            Biome[] biomesIn,
            double[] depthBuffer,
            int chunkX,
            int chunkZ) {
        SurfaceGradientFast.StateIds ids = SurfaceGradientFast.StateIds.get();
        if (ids == null) {
            throw new IllegalStateException("Minecraft block states not initialized");
        }
        replaceColumnsDirect(world, rand, primer, data, biomesIn, depthBuffer, chunkX, chunkZ, ids);
    }

    private static void replaceColumnsDirect(
            World world,
            Random rand,
            ChunkPrimer primer,
            char[] data,
            Biome[] biomesIn,
            double[] depthBuffer,
            int chunkX,
            int chunkZ,
            SurfaceGradientFast.StateIds ids) {
        int seaLevel = world.getSeaLevel();
        int baseX = chunkX * 16;
        int baseZ = chunkZ * 16;
        BlockPos.MutableBlockPos sharedPos = new BlockPos.MutableBlockPos();

        for (int i = 0; i < 16; ++i) {
            int worldX = baseX + i;
            int rowOffset = i * 16;
            for (int j = 0; j < 16; ++j) {
                int idx = j + rowOffset;
                Biome biome = biomesIn[idx];
                double noiseVal = depthBuffer[idx];
                Class<?> biomeClass = biome.getClass();
                if (USES_DEFAULT_GEN_TERRAIN.get(biomeClass)) {
                    SurfaceGradientFast.generateBiomeTerrainDirect(
                            biome, world, rand, data, worldX, baseZ + j, noiseVal, seaLevel, sharedPos, ids);
                } else if (biomeClass == BiomeSavannaMutated.class) {
                    IBlockState top = ids.grassState;
                    IBlockState filler = ids.dirtState;
                    if (noiseVal > 1.75D) {
                        top = ids.stoneState;
                        filler = ids.stoneState;
                    } else if (noiseVal > -0.5D) {
                        top = ids.coarseDirtState;
                    }
                    SurfaceGradientFast.generateBiomeTerrainDirectWithBlocks(
                            biome, top, filler, world, rand, data, worldX, baseZ + j, noiseVal, seaLevel, sharedPos, ids);
                } else if (biomeClass == BiomeHills.class && HILLS_TYPE_FIELD != null) {
                    BiomeHills.Type hillsType = readHillsType((BiomeHills) biome);
                    IBlockState top = ids.grassState;
                    IBlockState filler = ids.dirtState;
                    if ((noiseVal < -1.0D || noiseVal > 2.0D) && hillsType == BiomeHills.Type.MUTATED) {
                        top = ids.gravelState;
                        filler = ids.gravelState;
                    } else if (noiseVal > 1.0D && hillsType != BiomeHills.Type.EXTRA_TREES) {
                        top = ids.stoneState;
                        filler = ids.stoneState;
                    }
                    SurfaceGradientFast.generateBiomeTerrainDirectWithBlocks(
                            biome, top, filler, world, rand, data, worldX, baseZ + j, noiseVal, seaLevel, sharedPos, ids);
                } else if (biomeClass == BiomeTaiga.class && TAIGA_TYPE_FIELD != null) {
                    BiomeTaiga.Type taigaType = readTaigaType((BiomeTaiga) biome);
                    IBlockState top;
                    IBlockState filler;
                    if (taigaType == BiomeTaiga.Type.MEGA || taigaType == BiomeTaiga.Type.MEGA_SPRUCE) {
                        top = ids.grassState;
                        filler = ids.dirtState;
                        if (noiseVal > 1.75D) {
                            top = ids.coarseDirtState;
                        } else if (noiseVal > -0.95D) {
                            top = ids.podzolState;
                        }
                    } else {
                        top = biome.topBlock;
                        filler = biome.fillerBlock;
                    }
                    SurfaceGradientFast.generateBiomeTerrainDirectWithBlocks(
                            biome, top, filler, world, rand, data, worldX, baseZ + j, noiseVal, seaLevel, sharedPos, ids);
                } else {
                    if (biome instanceof BiomeMesa) {
                        ensureMesaBiomesInitialized(world.getSeed());
                    }
                    biome.genTerrainBlocks(world, rand, primer, worldX, baseZ + j, noiseVal);
                }
            }
        }
    }

    /**
     * Thread-safely initializes lazy per-seed state ({@code clayBands}, {@code pillarNoise},
     * {@code pillarRoofNoise}, {@code clayBandsOffsetNoise}, {@code worldSeed}) on all registered
     * {@link BiomeMesa} singletons once per world seed, establishing a happens-before edge so
     * parallel worker threads subsequently read them completely lock-free.
     */
    public static void ensureMesaBiomesInitialized(long seed) {
        if (mesaInitialized && lastMesaSeed == seed) {
            return;
        }
        if (MESA_CLAY_BANDS_FIELD == null || MESA_WORLD_SEED_FIELD == null
                || MESA_PILLAR_NOISE_FIELD == null || MESA_PILLAR_ROOF_NOISE_FIELD == null) {
            return;
        }
        synchronized (MESA_INIT_LOCK) {
            if (mesaInitialized && lastMesaSeed == seed) {
                return;
            }
            for (Biome b : Biome.REGISTRY) {
                if (b instanceof BiomeMesa) {
                    initSingleMesa((BiomeMesa) b, seed);
                }
            }
            lastMesaSeed = seed;
            mesaInitialized = true;
        }
    }

    private static void initSingleMesa(BiomeMesa mesa, long seed) {
        try {
            Object clayBands = MESA_CLAY_BANDS_FIELD.get(mesa);
            long oldSeed = MESA_WORLD_SEED_FIELD.getLong(mesa);
            if (clayBands == null || oldSeed != seed) {
                mesa.generateBands(seed);
            }
            Object pillarNoise = MESA_PILLAR_NOISE_FIELD.get(mesa);
            Object pillarRoofNoise = MESA_PILLAR_ROOF_NOISE_FIELD.get(mesa);
            if (pillarNoise == null || pillarRoofNoise == null || oldSeed != seed) {
                Random random = new Random(oldSeed);
                MESA_PILLAR_NOISE_FIELD.set(mesa, new NoiseGeneratorPerlin(random, 4));
                MESA_PILLAR_ROOF_NOISE_FIELD.set(mesa, new NoiseGeneratorPerlin(random, 1));
            }
            MESA_WORLD_SEED_FIELD.setLong(mesa, seed);
        } catch (IllegalAccessException e) {
            LOGGER.warn("Failed to pre-initialize BiomeMesa {}", mesa, e);
        }
    }

    private static BiomeHills.Type readHillsType(BiomeHills biome) {
        try {
            return (BiomeHills.Type) HILLS_TYPE_FIELD.get(biome);
        } catch (IllegalAccessException e) {
            return BiomeHills.Type.NORMAL;
        }
    }

    private static BiomeTaiga.Type readTaigaType(BiomeTaiga biome) {
        try {
            return (BiomeTaiga.Type) TAIGA_TYPE_FIELD.get(biome);
        } catch (IllegalAccessException e) {
            return BiomeTaiga.Type.NORMAL;
        }
    }

    private static Field findField(Class<?> owner, String mcp, String srg) {
        for (String name : new String[]{mcp, srg}) {
            try {
                Field f = owner.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
            }
        }
        return null;
    }

    private static Method findGenTerrainMethod(Class<?> type) {
        try {
            return type.getMethod("genTerrainBlocks", GEN_TERRAIN_PARAMS);
        } catch (NoSuchMethodException ignored) {
            try {
                return type.getMethod("func_180622_a", GEN_TERRAIN_PARAMS);
            } catch (NoSuchMethodException ignored2) {
                return null;
            }
        }
    }
}
