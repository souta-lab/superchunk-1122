package dev.superchunk.worldgen;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.worldgen.detailsimpl.surface.SurfaceSystemFast;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import net.minecraft.world.gen.ChunkGeneratorSettings;
import net.minecraft.world.gen.IChunkGenerator;
import net.minecraft.world.gen.MapGenBase;
import net.minecraft.world.gen.NoiseGeneratorPerlin;
import net.minecraft.world.gen.structure.MapGenStructure;
import net.minecraft.world.gen.structure.MapGenMineshaft;
import net.minecraft.world.gen.structure.MapGenScatteredFeature;
import net.minecraft.world.gen.structure.MapGenStronghold;
import net.minecraft.world.gen.structure.MapGenVillage;
import net.minecraft.world.gen.structure.StructureOceanMonument;
import net.minecraft.world.gen.structure.WoodlandMansion;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Random;

/**
 * Lock-free multi-threaded {@link ChunkGeneratorOverworld#generateChunk(int, int)}
 * driver. Each worker thread owns a private {@link ChunkGeneratorOverworld}
 * instance (private noise scratch buffers, {@code Random}, cave/ravine carvers)
 * while delegating structure starts to the canonical generator's six
 * {@code MapGenStructure} instances under their own per-structure monitors
 * (matching vanilla's {@code synchronized recursiveGenerate/generateStructure}).
 */
public final class ParallelOverworldGenerator {

    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-ParallelGen");

    private static final class Fields {
        static final Field RAND = find("rand", "field_185990_i");
        static final Field WORLD = find("world", "field_185995_n");
        static final Field MAP_FEATURES = find("mapFeaturesEnabled", "field_185996_o");
        static final Field SETTINGS = find("settings", "field_186000_s");
        static final Field CAVE = find("caveGenerator", "field_186003_v");
        static final Field RAVINE = find("ravineGenerator", "field_185979_A");
        static final Field SURFACE_NOISE = find("surfaceNoise", "field_185994_m");
        static final Field DEPTH_BUFFER = find("depthBuffer", "field_186002_u");
        static final Field STRONGHOLD = find("strongholdGenerator", "field_186004_w");
        static final Field VILLAGE = find("villageGenerator", "field_186005_x");
        static final Field MINESHAFT = find("mineshaftGenerator", "field_186006_y");
        static final Field SCATTERED = find("scatteredFeatureGenerator", "field_186007_z");
        static final Field MONUMENT = find("oceanMonumentGenerator", "field_185980_B");
        static final Field MANSION = find("woodlandMansionGenerator", "field_191060_C");
        static final boolean AVAILABLE = RAND != null && WORLD != null && MAP_FEATURES != null
                && SETTINGS != null && CAVE != null && RAVINE != null
                && STRONGHOLD != null && VILLAGE != null && MINESHAFT != null
                && SCATTERED != null && MONUMENT != null && MANSION != null;

        private static Field find(String mcp, String srg) {
            try {
                Field f = ChunkGeneratorOverworld.class.getDeclaredField(mcp);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
                try {
                    Field f = ChunkGeneratorOverworld.class.getDeclaredField(srg);
                    f.setAccessible(true);
                    return f;
                } catch (NoSuchFieldException e) {
                    return null;
                }
            }
        }
    }

    /**
     * Unit E deterministic structure registration (q-superchunk-port-0401,
     * limited construction for the solo-type / one-band subgroup of the
     * q-0398 residual).
     *
     * <p>Vanilla {@code MapGenBase.generate(world, x, z, primer)} registers
     * structure starts for the (2*range+1)^2 neighbourhood (range=8) as a
     * side effect of {@code recursiveGenerate}, in whatever order worker
     * threads happen to reach each chunk. Some {@code canSpawn} /
     * {@code getStructureStart} paths read the already-registered starts
     * (spacing and exclusion checks), so the registered set for a chunk
     * depended on registration timing. This pre-registration walks the
     * R=8 neighbourhood in strict coordinate order (x outer, z inner)
     * under the per-structure monitor and invokes
     * {@code recursiveGenerate} once per neighbour chunk, reproducing
     * exactly the per-chunk RNG seeding {@code MapGenBase.generate}
     * would use for that chunk ({@code rand.setSeed(worldSeed)},
     * two {@code nextLong}s, then
     * {@code rand.setSeed(nx*j ^ nz*k ^ worldSeed)} — the same formula
     * as {@code MapGenBase.setupChunkSeed}). {@code recursiveGenerate}
     * in {@code MapGenStructure} only registers the start into
     * {@code structureMap} (verified in the 1.12.2 decompiled source);
     * it writes nothing into the primer, so a throwaway primer is safe
     * and the chunk's own later {@code generate} calls find every start
     * already present and unchanged.
     */
    private static final class StructureRegistration {
        static final Method RECURSIVE_GENERATE = findRecursiveGenerate();
        static final Field BASE_RAND = findBaseField("rand", "field_75038_b");
        static final Field BASE_WORLD = findBaseField("world", "field_75039_c");
        static final boolean AVAILABLE = RECURSIVE_GENERATE != null && BASE_RAND != null && BASE_WORLD != null;

        private static Method findRecursiveGenerate() {
            for (String name : new String[]{"recursiveGenerate", "func_180701_a"}) {
                try {
                    Method m = MapGenBase.class.getDeclaredMethod(name,
                            World.class, int.class, int.class, int.class, int.class, ChunkPrimer.class);
                    m.setAccessible(true);
                    return m;
                } catch (NoSuchMethodException ignored) {
                }
            }
            return null;
        }

        private static Field findBaseField(String mcp, String srg) {
            for (String name : new String[]{mcp, srg}) {
                try {
                    Field f = MapGenBase.class.getDeclaredField(name);
                    f.setAccessible(true);
                    return f;
                } catch (NoSuchFieldException ignored) {
                }
            }
            return null;
        }
    }

    private static final int STRUCTURE_PREREGISTER_RADIUS = 8;

    private static boolean preregisterEnabled() {
        // q-superchunk-port-0406: unit E rejected (PREREG-0404 leg, q-0405).
        // No-config fallback is OFF as well, matching the config default.
        return SuperChunkMod.config() != null && SuperChunkMod.config().preregisterStructures();
    }

    private void preregisterStructureStarts(int x, int z) {
        if (!StructureRegistration.AVAILABLE) {
            return;
        }
        if (this.settings.useMineShafts && this.mineshaft != null) {
            preregisterOne(this.mineshaft, x, z);
        }
        if (this.settings.useVillages && this.village != null) {
            preregisterOne(this.village, x, z);
        }
        if (this.settings.useStrongholds && this.stronghold != null) {
            preregisterOne(this.stronghold, x, z);
        }
        if (this.settings.useTemples && this.scattered != null) {
            preregisterOne(this.scattered, x, z);
        }
        if (this.settings.useMonuments && this.monument != null) {
            preregisterOne(this.monument, x, z);
        }
        if (this.settings.useMansions && this.mansion != null) {
            preregisterOne(this.mansion, x, z);
        }
    }

    private void preregisterOne(MapGenStructure structure, int x, int z) {
        synchronized (this.structureLock) {
            synchronized (structure) {
                try {
                    Random rand = (Random) StructureRegistration.BASE_RAND.get(structure);
                    StructureRegistration.BASE_WORLD.set(structure, this.world);
                    ChunkPrimer dummy = new ChunkPrimer();
                    for (int nx = x - STRUCTURE_PREREGISTER_RADIUS; nx <= x + STRUCTURE_PREREGISTER_RADIUS; nx++) {
                        for (int nz = z - STRUCTURE_PREREGISTER_RADIUS; nz <= z + STRUCTURE_PREREGISTER_RADIUS; nz++) {
                            // Per-chunk seeding identical to MapGenBase.generate /
                            // setupChunkSeed for target (nx, nz).
                            rand.setSeed(this.seed);
                            long j = rand.nextLong();
                            long k = rand.nextLong();
                            rand.setSeed((long) nx * j ^ (long) nz * k ^ this.seed);
                            StructureRegistration.RECURSIVE_GENERATE.invoke(
                                    structure, this.world, nx, nz, nx, nz, dummy);
                        }
                    }
                } catch (Throwable t) {
                    // Registration is an ordering aid only; on any reflection
                    // failure the vanilla generate() path below still runs.
                    LOGGER.warn("Structure pre-registration declined for {}; falling back to vanilla order", structure, t);
                }
            }
        }
    }

    private static final class WorkerState {
        final ChunkGeneratorOverworld gen;
        final Random rand;
        final MapGenBase cave;
        final MapGenBase ravine;
        final NoiseGeneratorPerlin surfaceNoise;
        double[] depthBuffer;
        Biome[] biomes = new Biome[256];

        WorkerState(ChunkGeneratorOverworld gen, Random rand, MapGenBase cave, MapGenBase ravine,
                    NoiseGeneratorPerlin surfaceNoise, double[] depthBuffer) {
            this.gen = gen;
            this.rand = rand;
            this.cave = cave;
            this.ravine = ravine;
            this.surfaceNoise = surfaceNoise;
            this.depthBuffer = depthBuffer;
        }
    }

    private final World world;
    private final ChunkGeneratorOverworld canonicalGenerator;
    private final long seed;
    private final boolean mapFeaturesEnabled;
    private final String generatorOptions;
    private final ChunkGeneratorSettings settings;
    private final MapGenStronghold stronghold;
    private final MapGenVillage village;
    private final MapGenMineshaft mineshaft;
    private final MapGenScatteredFeature scattered;
    private final StructureOceanMonument monument;
    private final WoodlandMansion mansion;
    /**
     * Guards structure-start generation across all six {@link MapGenStructure}
     * instances (q-superchunk-port-0482). Four vanilla structure generators
     * ({@code MapGenVillage}, {@code MapGenScatteredFeature},
     * {@code StructureOceanMonument}, {@code WoodlandMansion}) call
     * {@link World#setRandomSeed(int, int, int)} inside
     * {@code canSpawnStructureAtCoords}, which mutates and returns the single
     * shared {@code World.rand} field. Locking only per-structure allowed
     * concurrent workers in different structures (e.g. village vs scattered
     * feature) to corrupt {@code World.rand} mid-check and register spurious
     * structure starts. Lock hierarchy is strictly
     * {@code structureLock -> per-structure monitor}.
     */
    private final Object structureLock = new Object();
    private final ThreadLocal<WorkerState> workerLocal;

    private ParallelOverworldGenerator(ChunkGeneratorOverworld canonicalGenerator, World world,
                                       boolean mapFeaturesEnabled, ChunkGeneratorSettings settings,
                                       MapGenStronghold stronghold, MapGenVillage village, MapGenMineshaft mineshaft,
                                       MapGenScatteredFeature scattered, StructureOceanMonument monument,
                                       WoodlandMansion mansion) {
        this.canonicalGenerator = canonicalGenerator;
        this.world = world;
        this.seed = world.getSeed();
        this.mapFeaturesEnabled = mapFeaturesEnabled;
        this.generatorOptions = world.getWorldInfo().getGeneratorOptions();
        this.settings = settings;
        this.stronghold = stronghold;
        this.village = village;
        this.mineshaft = mineshaft;
        this.scattered = scattered;
        this.monument = monument;
        this.mansion = mansion;
        SurfaceSystemFast.ensureMesaBiomesInitialized(this.seed);
        this.workerLocal = ThreadLocal.withInitial(this::createWorkerState);
    }

    public static ParallelOverworldGenerator tryCreate(IChunkGenerator generator) {
        if (!Fields.AVAILABLE || generator == null || generator.getClass() != ChunkGeneratorOverworld.class) {
            return null;
        }
        try {
            World world = (World) Fields.WORLD.get(generator);
            boolean mapFeatures = Fields.MAP_FEATURES.getBoolean(generator);
            ChunkGeneratorSettings settings = (ChunkGeneratorSettings) Fields.SETTINGS.get(generator);
            if (world == null || settings == null) {
                return null;
            }
            return new ParallelOverworldGenerator(
                    (ChunkGeneratorOverworld) generator,
                    world,
                    mapFeatures,
                    settings,
                    (MapGenStronghold) Fields.STRONGHOLD.get(generator),
                    (MapGenVillage) Fields.VILLAGE.get(generator),
                    (MapGenMineshaft) Fields.MINESHAFT.get(generator),
                    (MapGenScatteredFeature) Fields.SCATTERED.get(generator),
                    (StructureOceanMonument) Fields.MONUMENT.get(generator),
                    (WoodlandMansion) Fields.MANSION.get(generator));
        } catch (Throwable t) {
            LOGGER.warn("ParallelOverworldGenerator init declined; falling back to genLock", t);
            return null;
        }
    }

    private WorkerState createWorkerState() {
        try {
            ChunkGeneratorOverworld clone = new ChunkGeneratorOverworld(
                    this.world, this.seed, this.mapFeaturesEnabled, this.generatorOptions);
            // Register the clone as a GPU prefetch consumer of the canonical
            // generator (q-superchunk-port-0306): batch prefetch entries are
            // stored under the canonical instance, and this registration is
            // what lets the clone's setBlocksInChunk consume them when
            // gpu.enabled runs generation in parallel.
            dev.superchunk.gpu.OverworldGpuTerrain.registerWorkerGenerator(
                    this.canonicalGenerator, clone);
            // Share canonical synchronized MapGenStructure instances so worker
            // populate() sees and updates the exact same structureMap.
            Fields.STRONGHOLD.set(clone, this.stronghold);
            Fields.VILLAGE.set(clone, this.village);
            Fields.MINESHAFT.set(clone, this.mineshaft);
            Fields.SCATTERED.set(clone, this.scattered);
            Fields.MONUMENT.set(clone, this.monument);
            Fields.MANSION.set(clone, this.mansion);
            return new WorkerState(
                    clone,
                    (Random) Fields.RAND.get(clone),
                    (MapGenBase) Fields.CAVE.get(clone),
                    (MapGenBase) Fields.RAVINE.get(clone),
                    Fields.SURFACE_NOISE != null ? (NoiseGeneratorPerlin) Fields.SURFACE_NOISE.get(clone) : null,
                    Fields.DEPTH_BUFFER != null ? (double[]) Fields.DEPTH_BUFFER.get(clone) : new double[256]);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Failed to initialize worker ChunkGeneratorOverworld", e);
        }
    }

    /**
     * Generates a vanilla-parity Overworld chunk completely lock-free across
     * worker threads (except per-structure monitors on the canonical
     * {@code MapGenStructure} instances).
     */
    /** Returns this worker thread's private ChunkGeneratorOverworld (sharing canonical structures). */
    public ChunkGeneratorOverworld workerGenerator() {
        return this.workerLocal.get().gen;
    }

    public Chunk generateChunk(int x, int z) {
        WorkerState ws = this.workerLocal.get();
        ws.rand.setSeed((long) x * 341873128712L + (long) z * 132897987541L);
        // Unit E (q-superchunk-port-0401): deterministically pre-register
        // every structure start within R=8 in coordinate order before this
        // chunk's primer is built, so registration timing cannot change
        // what this chunk's own structure generation sees.
        // q-superchunk-port-0405: worldgen.preregisterStructures=false
        // removes the unit E code path entirely (Phase 1A control arm).
        // The startup log line in SuperChunkMod is the config evidence.
        if (this.mapFeaturesEnabled && preregisterEnabled()) {
            preregisterStructureStarts(x, z);
        }
        ChunkPrimer primer = new ChunkPrimer();
        ws.gen.setBlocksInChunk(x, z, primer);
        ws.biomes = this.world.getBiomeProvider().getBiomes(ws.biomes, x * 16, z * 16, 16, 16);
        double[] updatedDepth = ws.surfaceNoise != null
                ? SurfaceSystemFast.tryReplaceBiomeBlocks(
                        ws.gen, this.world, ws.rand, ws.surfaceNoise, ws.depthBuffer, x, z, primer, ws.biomes)
                : null;
        if (updatedDepth != null) {
            ws.depthBuffer = updatedDepth;
        } else {
            ws.gen.replaceBiomeBlocks(x, z, primer, ws.biomes);
        }

        if (this.settings.useCaves) {
            ws.cave.generate(this.world, x, z, primer);
        }
        if (this.settings.useRavines) {
            ws.ravine.generate(this.world, x, z, primer);
        }

        if (this.mapFeaturesEnabled) {
            synchronized (this.structureLock) {
                if (this.settings.useMineShafts && this.mineshaft != null) {
                    synchronized (this.mineshaft) {
                        this.mineshaft.generate(this.world, x, z, primer);
                    }
                }
                if (this.settings.useVillages && this.village != null) {
                    synchronized (this.village) {
                        this.village.generate(this.world, x, z, primer);
                    }
                }
                if (this.settings.useStrongholds && this.stronghold != null) {
                    synchronized (this.stronghold) {
                        this.stronghold.generate(this.world, x, z, primer);
                    }
                }
                if (this.settings.useTemples && this.scattered != null) {
                    synchronized (this.scattered) {
                        this.scattered.generate(this.world, x, z, primer);
                    }
                }
                if (this.settings.useMonuments && this.monument != null) {
                    synchronized (this.monument) {
                        this.monument.generate(this.world, x, z, primer);
                    }
                }
                if (this.settings.useMansions && this.mansion != null) {
                    synchronized (this.mansion) {
                        this.mansion.generate(this.world, x, z, primer);
                    }
                }
            }
        }

        Chunk chunk = new Chunk(this.world, primer, x, z);
        byte[] biomeIds = chunk.getBiomeArray();
        for (int i = 0; i < biomeIds.length; ++i) {
            biomeIds[i] = (byte) Biome.getIdForBiome(ws.biomes[i]);
        }
        chunk.generateSkylightMap();
        return chunk;
    }
}
