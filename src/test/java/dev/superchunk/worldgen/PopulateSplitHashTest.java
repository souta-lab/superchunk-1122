package dev.superchunk.worldgen;

import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.block.state.IBlockState;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeProvider;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import net.minecraft.world.storage.ISaveHandler;
import net.minecraft.world.storage.MapStorage;
import net.minecraft.world.storage.WorldInfo;
import net.minecraft.world.gen.structure.template.TemplateManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * q-superchunk-port-0458: Phase 1A populate bit-exact gate instrument.
 *
 * Gate conditions FIXED at registration (PREREG-terr-populate-gate-REGISTERED
 * section 2, populate arm; no reroll, no relaxation):
 *  - seed = 2121213, window x=6..38, z=-4..28 (n=1089)
 *  - precondition: vanilla single-thread ST1 vs ST2 (generate+populate,
 *    canonical order) split-hash difference = 0 on every component
 *    (sections / blocksOnly / blockLight / skyLight / tileEntities)
 *  - gate: SuperChunk parallel generate (ParallelOverworldGenerator,
 *    INTCACHE_SAFE_TL) + single-thread populate vs vanilla single-thread
 *    generate+populate split-hash difference = 0 on every component.
 *
 * Populate spills decoration into the 1-chunk border, so generation covers
 * the window expanded by 1 chunk on every side; hashes are taken only for
 * window chunks, after the whole populate pass has finished.
 */
class PopulateSplitHashTest {

    private static final long SEED = 2121213L;
    private static final int X_MIN = 6;
    private static final int X_MAX = 38;
    private static final int Z_MIN = -4;
    private static final int Z_MAX = 28;
    private static final int SIDE = 33;
    private static final int TOTAL = SIDE * SIDE; // 1089

    private record PopHashes(int cx, int cz, long sections, long blocks,
                             long blockLight, long skyLight, long tileEntities) {}

    /**
     * q-superchunk-port-0475 (follow-on of the q-0465 diagnosis): constructor
     * defaults of every registered Biome singleton's stateful
     * topBlock/fillerBlock fields, captured once after Bootstrap. Vanilla
     * replaceBiomeBlocks mutates these singletons (e.g. BiomeSavannaMutated
     * topBlock ends a vanilla arm as coarse_dirt), while the parallel
     * SurfaceSystemFast never writes them; without an inter-arm restore the
     * residue of the st arms leaks into the par arm and fabricates gate
     * differences (q-0465: 5/1089 polluted vs 0/1089 clean). Every arm of
     * this gate therefore restores the snapshot before it starts, matching
     * the clean single-run production condition.
     */
    private static final Map<Biome, IBlockState[]> BIOME_SINGLETON_DEFAULTS = new java.util.IdentityHashMap<>();

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
        BIOME_SINGLETON_DEFAULTS.clear();
        for (Biome b : net.minecraftforge.fml.common.registry.ForgeRegistries.BIOMES.getValuesCollection()) {
            if (b != null) {
                BIOME_SINGLETON_DEFAULTS.put(b, new IBlockState[]{b.topBlock, b.fillerBlock});
            }
        }
    }

    /*
     * q-superchunk-port-0475 topBlock ruling (production semantics layer):
     * the only non-biome readers of Biome.topBlock are the vanilla
     * MapGenCaves, MapGenRavine and WorldGenLakes (q-0463 section 3.1,
     * javap-verified), and SuperChunk reuses those vanilla classes as-is.
     * In vanilla they observe whatever the singleton holds at carve /
     * populate time, i.e. a side effect of the last replaceBiomeBlocks
     * column processed (BiomeSavannaMutated can read back as coarse_dirt
     * or stone) -- an order-dependent vanilla quirk, not a per-position
     * surface value. RULING: the parallel surface pass intentionally does
     * NOT reproduce that singleton side effect (writing it from parallel
     * workers would be a data race and would break the TerrBase invariant
     * that the fast path never mutates the singletons); carvers and lakes
     * on the par path therefore observe the constructor defaults. Any
     * future gate divergence attributable solely to this quirk is a known
     * specification difference, not a regression. This gate is measured
     * in the clean condition defined here: every arm starts from the
     * constructor defaults, exactly as a clean single production run.
     */

    /** Restore all Biome singleton topBlock/fillerBlock fields to constructor defaults. */
    private static void restoreBiomeSingletons() {
        for (Map.Entry<Biome, IBlockState[]> e : BIOME_SINGLETON_DEFAULTS.entrySet()) {
            e.getKey().topBlock = e.getValue()[0];
            e.getKey().fillerBlock = e.getValue()[1];
        }
    }

    @Test
    void populateGateVanillaStVsParallelGenerate() {
        List<int[]> window = new ArrayList<>(TOTAL);
        for (int cx = X_MIN; cx <= X_MAX; cx++) {
            for (int cz = Z_MIN; cz <= Z_MAX; cz++) {
                window.add(new int[]{cx, cz});
            }
        }
        assertEquals(TOTAL, window.size());

        PopHashes[] st1 = runPipeline(false);
        PopHashes[] st2 = runPipeline(false);
        Summary repeat = compare("POP_ST1_vs_ST2", st1, st2);
        assertEquals(0, repeat.sections, "POP precondition: ST1 vs ST2 sections must be 0");
        assertEquals(0, repeat.blocks, "POP precondition: ST1 vs ST2 blocksOnly must be 0");
        assertEquals(0, repeat.blockLight, "POP precondition: ST1 vs ST2 blockLight must be 0");
        assertEquals(0, repeat.skyLight, "POP precondition: ST1 vs ST2 skyLight must be 0");
        assertEquals(0, repeat.tileEntities, "POP precondition: ST1 vs ST2 tileEntities must be 0");

        PopHashes[] par = runPipeline(true);
        Summary gate = compare("POP_PARGEN_vs_ST1", par, st1);
        assertEquals(0, gate.sections, "POP gate: PARGEN vs ST1 sections must be 0");
        assertEquals(0, gate.blocks, "POP gate: PARGEN vs ST1 blocksOnly must be 0");
        assertEquals(0, gate.blockLight, "POP gate: PARGEN vs ST1 blockLight must be 0");
        assertEquals(0, gate.skyLight, "POP gate: PARGEN vs ST1 skyLight must be 0");
        assertEquals(0, gate.tileEntities, "POP gate: PARGEN vs ST1 tileEntities must be 0");
    }

    /**
     * q-superchunk-port-0460 re-gate arm: same fixed conditions (seed, window,
     * 0 bar) as the registered gate, but the parallel generation runs on a
     * 4-thread pool (Condition C equivalent). The registered single-thread
     * gate method above is unchanged.
     */
    @Test
    void populateGateParallelGenerate4Threads() throws Exception {
        PopHashes[] st1 = runPipeline(false);
        PopHashes[] par4 = runPipelineParallel4();
        Summary gate = compare("POP_PARGEN4_vs_ST1", par4, st1);
        assertEquals(0, gate.sections, "POP re-gate (4-thread): PARGEN4 vs ST1 sections must be 0");
        assertEquals(0, gate.blocks, "POP re-gate (4-thread): PARGEN4 vs ST1 blocksOnly must be 0");
        assertEquals(0, gate.blockLight, "POP re-gate (4-thread): PARGEN4 vs ST1 blockLight must be 0");
        assertEquals(0, gate.skyLight, "POP re-gate (4-thread): PARGEN4 vs ST1 skyLight must be 0");
        assertEquals(0, gate.tileEntities, "POP re-gate (4-thread): PARGEN4 vs ST1 tileEntities must be 0");
    }

    private static PopHashes[] runPipelineParallel4() throws Exception {
        restoreBiomeSingletons();
        Map<Long, Chunk> chunks = new java.util.concurrent.ConcurrentHashMap<>();
        // q-superchunk-port-0482: emulate IntCacheMixin + BiomeProviderThreadLocalMixin
        // (TerrBaseSplitHashTest Condition C / INTCACHE_SAFE_TL) in plain JUnit where
        // MixinBooter is absent.
        World world = createPopulateWorld(chunks, true);
        ChunkGeneratorOverworld vanilla = new ChunkGeneratorOverworld(
                world, SEED, true, world.getWorldInfo().getGeneratorOptions());
        ParallelOverworldGenerator par = ParallelOverworldGenerator.tryCreate(vanilla);
        assertNotNull(par, "ParallelOverworldGenerator.tryCreate returned null");
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(4);
        try {
            java.util.List<java.util.concurrent.Future<?>> futures = new ArrayList<>();
            for (int cx = X_MIN - 1; cx <= X_MAX + 1; cx++) {
                for (int cz = Z_MIN - 1; cz <= Z_MAX + 1; cz++) {
                    final int fx = cx, fz = cz;
                    futures.add(pool.submit(() -> {
                        Chunk c = par.generateChunk(fx, fz);
                        chunks.put(key(fx, fz), c);
                    }));
                }
            }
            for (java.util.concurrent.Future<?> f : futures) {
                f.get();
            }
        } finally {
            pool.shutdown();
        }
        for (int cx = X_MIN; cx <= X_MAX; cx++) {
            for (int cz = Z_MIN; cz <= Z_MAX; cz++) {
                vanilla.populate(cx, cz);
            }
        }
        PopHashes[] out = new PopHashes[TOTAL];
        for (int cx = X_MIN; cx <= X_MAX; cx++) {
            for (int cz = Z_MIN; cz <= Z_MAX; cz++) {
                Chunk c = chunks.get(key(cx, cz));
                int idx = (cx - X_MIN) * SIDE + (cz - Z_MIN);
                out[idx] = new PopHashes(cx, cz,
                        PopulateSplitHash.sectionsHash(c),
                        PopulateSplitHash.blocksOnlyHash(c),
                        PopulateSplitHash.blockLightHash(c),
                        PopulateSplitHash.skyLightHash(c),
                        PopulateSplitHash.tileEntityHash(c));
            }
        }
        return out;
    }

    /** Generate (window+border) then populate (window, canonical order), then hash window. */
    private static PopHashes[] runPipeline(boolean parallelGenerate) {
        restoreBiomeSingletons();
        Map<Long, Chunk> chunks = new HashMap<>();
        World world = createPopulateWorld(chunks, false);
        ChunkGeneratorOverworld vanilla = new ChunkGeneratorOverworld(
                world, SEED, true, world.getWorldInfo().getGeneratorOptions());
        ParallelOverworldGenerator par = null;
        if (parallelGenerate) {
            par = ParallelOverworldGenerator.tryCreate(vanilla);
            assertNotNull(par, "ParallelOverworldGenerator.tryCreate returned null");
        }
        for (int cx = X_MIN - 1; cx <= X_MAX + 1; cx++) {
            for (int cz = Z_MIN - 1; cz <= Z_MAX + 1; cz++) {
                Chunk c = parallelGenerate ? par.generateChunk(cx, cz) : vanilla.generateChunk(cx, cz);
                chunks.put(key(cx, cz), c);
            }
        }
        for (int cx = X_MIN; cx <= X_MAX; cx++) {
            for (int cz = Z_MIN; cz <= Z_MAX; cz++) {
                vanilla.populate(cx, cz);
            }
        }
        PopHashes[] out = new PopHashes[TOTAL];
        for (int cx = X_MIN; cx <= X_MAX; cx++) {
            for (int cz = Z_MIN; cz <= Z_MAX; cz++) {
                Chunk c = chunks.get(key(cx, cz));
                int idx = (cx - X_MIN) * SIDE + (cz - Z_MIN);
                out[idx] = new PopHashes(cx, cz,
                        PopulateSplitHash.sectionsHash(c),
                        PopulateSplitHash.blocksOnlyHash(c),
                        PopulateSplitHash.blockLightHash(c),
                        PopulateSplitHash.skyLightHash(c),
                        PopulateSplitHash.tileEntityHash(c));
            }
        }
        return out;
    }

    private static long key(int cx, int cz) {
        return ((long) cx << 32) | (cz & 0xffffffffL);
    }

    private static final class Summary {
        int sections, blocks, blockLight, skyLight, tileEntities;
        final List<String> samples = new ArrayList<>();
    }

    private static Summary compare(String label, PopHashes[] lhs, PopHashes[] rhs) {
        Summary s = new Summary();
        for (int i = 0; i < TOTAL; i++) {
            PopHashes a = lhs[i], b = rhs[i];
            boolean sec = a.sections != b.sections;
            boolean blk = a.blocks != b.blocks;
            boolean bl = a.blockLight != b.blockLight;
            boolean sky = a.skyLight != b.skyLight;
            boolean te = a.tileEntities != b.tileEntities;
            if (sec) s.sections++;
            if (blk) s.blocks++;
            if (bl) s.blockLight++;
            if (sky) s.skyLight++;
            if (te) s.tileEntities++;
            if ((sec || blk || bl || sky || te) && s.samples.size() < 20) {
                s.samples.add("(" + a.cx + "," + a.cz + ")");
            }
        }
        System.out.printf("POP_SPLIT_RESULT label=%s total=%d sections=%d blocksOnly=%d "
                        + "blockLight=%d skyLight=%d tileEntities=%d samples=%s%n",
                label, TOTAL, s.sections, s.blocks, s.blockLight, s.skyLight,
                s.tileEntities, s.samples);
        return s;
    }

    /**
     * q-superchunk-port-0482: Emulates {@code IntCacheMixin} +
     * {@code BiomeProviderThreadLocalMixin} safety in plain JUnit (where
     * MixinBooter is absent, so vanilla {@code BiomeProvider} shares
     * {@code GenLayer.chunkSeed}/{@code BiomeCache} and static
     * {@code IntCache.resetIntCache()} aliases arrays across concurrent
     * worker threads), matching {@code TerrBaseSplitHashTest} Condition C
     * ({@code INTCACHE_SAFE_TL}).
     */
    private static final class SyncIntCacheBiomeProvider extends BiomeProvider {
        private static final Object INT_CACHE_LOCK = new Object();

        SyncIntCacheBiomeProvider(WorldInfo info) {
            super(info);
        }

        @Override
        public Biome[] getBiomesForGeneration(Biome[] biomes, int x, int z, int width, int height) {
            synchronized (INT_CACHE_LOCK) {
                return super.getBiomesForGeneration(biomes, x, z, width, height);
            }
        }

        @Override
        public Biome[] getBiomes(Biome[] listToReuse, int x, int z, int width, int length) {
            synchronized (INT_CACHE_LOCK) {
                return super.getBiomes(listToReuse, x, z, width, length);
            }
        }

        @Override
        public Biome[] getBiomes(Biome[] listToReuse, int x, int z, int width, int length, boolean cacheFlag) {
            synchronized (INT_CACHE_LOCK) {
                return super.getBiomes(listToReuse, x, z, width, length, cacheFlag);
            }
        }

        @Override
        public boolean areBiomesViable(int x, int z, int radius, List<Biome> allowed) {
            synchronized (INT_CACHE_LOCK) {
                return super.areBiomesViable(x, z, radius, allowed);
            }
        }

        @Override
        public net.minecraft.util.math.BlockPos findBiomePosition(
                int x, int z, int range, List<Biome> biomes, java.util.Random random) {
            synchronized (INT_CACHE_LOCK) {
                return super.findBiomePosition(x, z, range, biomes, random);
            }
        }

        @Override
        public Biome getBiome(net.minecraft.util.math.BlockPos pos) {
            synchronized (INT_CACHE_LOCK) {
                return super.getBiome(pos);
            }
        }

        @Override
        public Biome getBiome(net.minecraft.util.math.BlockPos pos, Biome defaultBiome) {
            synchronized (INT_CACHE_LOCK) {
                return super.getBiome(pos, defaultBiome);
            }
        }

        @Override
        public void cleanupCache() {
            synchronized (INT_CACHE_LOCK) {
                super.cleanupCache();
            }
        }
    }

    private static World createPopulateWorld(Map<Long, Chunk> chunks, boolean syncIntCache) {
        WorldSettings settings = new WorldSettings(SEED, GameType.SURVIVAL, true, false, WorldType.DEFAULT);
        WorldInfo info = new WorldInfo(settings, "sc-0458-populate-gate");
        // q-superchunk-port-0459 (follow-on seat found during the gate run):
        // populate reaches WorldGenFossils, which needs a save handler for the
        // structure template manager. The previous null handler NPEd there,
        // after the chunkProvider seat was fixed. Stub it in-memory.
        ISaveHandler saveHandler = new ISaveHandler() {
            private final java.io.File dir =
                    new java.io.File(System.getProperty("java.io.tmpdir"), "sc-populate-gate");
            private final TemplateManager templates = new TemplateManager(
                    new java.io.File(dir, "structures").toString(),
                    net.minecraft.util.datafix.DataFixesManager.createFixer());

            @Override public WorldInfo loadWorldInfo() { return info; }
            @Override public void checkSessionLock() { }
            @Override public net.minecraft.world.chunk.storage.IChunkLoader getChunkLoader(
                    net.minecraft.world.WorldProvider provider) { return null; }
            @Override public void saveWorldInfoWithPlayer(WorldInfo w,
                    net.minecraft.nbt.NBTTagCompound nbt) { }
            @Override public void saveWorldInfo(WorldInfo w) { }
            @Override public net.minecraft.world.storage.IPlayerFileData getPlayerNBTManager() {
                return null;
            }
            @Override public void flush() { }
            @Override public java.io.File getWorldDirectory() { return dir; }
            @Override public java.io.File getMapFileFromName(String name) {
                return new java.io.File(dir, name + ".dat");
            }
            @Override public TemplateManager getStructureTemplateManager() { return templates; }
        };
        WorldProviderSurface provider = new WorldProviderSurface() {
            @Override
            protected void init() {
                this.hasSkyLight = true;
                this.biomeProvider = syncIntCache
                        ? new SyncIntCacheBiomeProvider(this.world.getWorldInfo())
                        : new BiomeProvider(this.world.getWorldInfo());
            }
        };
        final World[] worldRef = new World[1];
        World world = new World(saveHandler, info, provider, new Profiler(), false) {
            private final MapStorage stubStorage = new MapStorage(null);
            @Override
            protected IChunkProvider createChunkProvider() {
                return new IChunkProvider() {
                @Nullable
                @Override
                public Chunk getLoadedChunk(int x, int z) {
                    return chunks.get(key(x, z));
                }

                @Override
                public Chunk provideChunk(int x, int z) {
                    Chunk c = chunks.get(key(x, z));
                    if (c == null) {
                        c = new Chunk(worldRef[0], x, z);
                        chunks.put(key(x, z), c);
                    }
                    return c;
                }

                @Override
                public boolean tick() {
                    return false;
                }

                @Override
                public String makeString() {
                    return "PopulateGateStub";
                }

                @Override
                public boolean isChunkGeneratedAt(int x, int z) {
                    return chunks.containsKey(key(x, z));
                }
            };
            }

            {
                this.mapStorage = this.stubStorage;
            }

            @Override
            public MapStorage getMapStorage() {
                return this.stubStorage;
            }

            @Override
            public MapStorage getPerWorldStorage() {
                return this.stubStorage;
            }

            @Override
            protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) {
                return chunks.containsKey(key(x, z));
            }
        };
        worldRef[0] = world;
        provider.setWorld(world);
        world.setSeaLevel(63);
        injectChunkProviderField(world);
        return world;
    }

    /**
     * q-superchunk-port-0459: plain (non-server) World never assigns its
     * chunkProvider field (WorldServer does), but World.getChunk() reads the
     * field directly, so ChunkGeneratorOverworld.populate() NPEs on the first
     * world access. Inject the stub provider into the field via reflection.
     */
    private static void injectChunkProviderField(World world) {
        try {
            // World.getChunkProvider() is a plain field getter in 1.12.2 (no lazy
            // creation), so obtain the stub by invoking createChunkProvider().
            java.lang.reflect.Method m = World.class.getDeclaredMethod("createChunkProvider");
            m.setAccessible(true);
            IChunkProvider stub = (IChunkProvider) m.invoke(world);
            assertNotNull(stub, "stub chunk provider must exist");
            java.lang.reflect.Field f = World.class.getDeclaredField("chunkProvider");
            f.setAccessible(true);
            if (f.get(world) == null) {
                f.set(world, stub);
            }
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("failed to inject World.chunkProvider stub", e);
        }
    }
}
