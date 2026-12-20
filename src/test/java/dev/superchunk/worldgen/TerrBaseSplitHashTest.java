package dev.superchunk.worldgen;

import dev.superchunk.SuperChunkMod;
import net.minecraft.block.Block;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeProvider;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import net.minecraft.world.storage.ISaveHandler;
import net.minecraft.world.storage.MapStorage;
import net.minecraft.world.storage.WorldInfo;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.io.BufferedWriter;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * q-superchunk-port-0451: Phase 1A (terr) BASE split-hash measurement.
 * PREREG-FIXED (sc-0448terrbase2-1220/PREREG-FIXED.md):
 *  - seed = 2121213 (fixed, no reroll)
 *  - target = BASE (immediately after generateChunk, no populate)
 *  - window = 33x33 = 1089 chunks (x=6..38, z=-4..28; covers all 86 K1-K2 mismatch chunks)
 *  - preregisterStructures = false (matching 443 leg config)
 *  - precondition: single-thread repeat ST1 vs ST2 must have 0 mismatches.
 */
class TerrBaseSplitHashTest {

    private static final long SEED = 2121213L;
    private static final int X_MIN = 6;
    private static final int X_MAX = 38;
    private static final int Z_MIN = -4;
    private static final int Z_MAX = 28;
    private static final int SIDE = 33;
    private static final int TOTAL = SIDE * SIDE; // 1089
    private static final int WORKERS = 4;

    private record ChunkHashes(int cx, int cz, long sections, long blocks, long blockLight, long skyLight) {}

    private enum BiomeMode {
        /** Exact mirror of BiomeProviderThreadLocalMixin: getBiomes/getBiomesForGeneration TL, others shared. */
        PROD_MIRROR,
        /** Fully thread-local BiomeProvider for every method (isolates MapGenStructure/skylight from BiomeProvider). */
        FULL_TL,
        /** Emulates IntCacheMixin safety in plain JUnit (no Mixin runtime): serializes GenLayer/IntCache access. */
        INTCACHE_SAFE_TL
    }

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @Test
    void instrumentDeterminismAndSeparation() throws Exception {
        Field f = Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        Unsafe unsafe = (Unsafe) f.get(null);
        Field storageField = Chunk.class.getDeclaredField("storageArrays");
        storageField.setAccessible(true);

        Chunk a = makeSyntheticChunk(unsafe, storageField, false, false, false);
        Chunk b = makeSyntheticChunk(unsafe, storageField, false, false, false);
        long ab = TerrBaseSplitHash.blocksOnlyHash(a);
        long as = TerrBaseSplitHash.skyLightHash(a);
        long al = TerrBaseSplitHash.blockLightHash(a);
        long asec = TerrBaseSplitHash.sectionsHash(a);

        assertEquals(ab, TerrBaseSplitHash.blocksOnlyHash(b));
        assertEquals(as, TerrBaseSplitHash.skyLightHash(b));
        assertEquals(al, TerrBaseSplitHash.blockLightHash(b));
        assertEquals(asec, TerrBaseSplitHash.sectionsHash(b));

        for (int i = 0; i < 100; i++) {
            assertEquals(ab, TerrBaseSplitHash.blocksOnlyHash(a));
            assertEquals(as, TerrBaseSplitHash.skyLightHash(a));
            assertEquals(al, TerrBaseSplitHash.blockLightHash(a));
            assertEquals(asec, TerrBaseSplitHash.sectionsHash(a));
        }

        Chunk sky = makeSyntheticChunk(unsafe, storageField, true, false, false);
        assertEquals(ab, TerrBaseSplitHash.blocksOnlyHash(sky));
        assertNotEquals(as, TerrBaseSplitHash.skyLightHash(sky));
        assertEquals(al, TerrBaseSplitHash.blockLightHash(sky));
        assertNotEquals(asec, TerrBaseSplitHash.sectionsHash(sky));

        Chunk blk = makeSyntheticChunk(unsafe, storageField, false, true, false);
        assertNotEquals(ab, TerrBaseSplitHash.blocksOnlyHash(blk));
        assertEquals(as, TerrBaseSplitHash.skyLightHash(blk));
        assertEquals(al, TerrBaseSplitHash.blockLightHash(blk));
        assertNotEquals(asec, TerrBaseSplitHash.sectionsHash(blk));

        Chunk bl2 = makeSyntheticChunk(unsafe, storageField, false, false, true);
        assertEquals(ab, TerrBaseSplitHash.blocksOnlyHash(bl2));
        assertEquals(as, TerrBaseSplitHash.skyLightHash(bl2));
        assertNotEquals(al, TerrBaseSplitHash.blockLightHash(bl2));
        assertNotEquals(asec, TerrBaseSplitHash.sectionsHash(bl2));

        System.out.printf("INSTRUMENT_OK base blocks=%016x sky=%016x blockLight=%016x sections=%016x%n",
                ab, as, al, asec);
    }

    private static Chunk makeSyntheticChunk(Unsafe unsafe, Field storageField,
                                            boolean perturbSky, boolean perturbBlock,
                                            boolean perturbBlockLight) throws Exception {
        Chunk c = (Chunk) unsafe.allocateInstance(Chunk.class);
        ExtendedBlockStorage[] arr = new ExtendedBlockStorage[16];
        ExtendedBlockStorage s0 = new ExtendedBlockStorage(0, true);
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                for (int y = 0; y < 4; y++) {
                    s0.set(x, y, z, Block.getBlockById(1).getDefaultState());
                }
                for (int y = 4; y < 6; y++) {
                    s0.set(x, y, z, Block.getBlockById(3).getDefaultState());
                }
            }
        }
        if (perturbBlock) {
            s0.set(7, 5, 7, Block.getBlockById(2).getDefaultState());
        }
        if (perturbSky) {
            s0.getSkyLight().set(3, 10, 3, 7);
        }
        if (perturbBlockLight) {
            s0.getBlockLight().set(4, 10, 4, 9);
        }
        arr[0] = s0;
        storageField.set(c, arr);
        return c;
    }

    @Test
    void phase1aBaseSplitHashMeasurement() throws Exception {
        assertTrue(SuperChunkMod.config() == null || !SuperChunkMod.config().preregisterStructures(),
                "PREREG-FIXED requires preregisterStructures=false");

        List<int[]> canonicalOrder = new ArrayList<>(TOTAL);
        for (int cx = X_MIN; cx <= X_MAX; cx++) {
            for (int cz = Z_MIN; cz <= Z_MAX; cz++) {
                canonicalOrder.add(new int[]{cx, cz});
            }
        }
        assertEquals(TOTAL, canonicalOrder.size());

        List<int[]> reverseOrder = new ArrayList<>(canonicalOrder);
        Collections.reverse(reverseOrder);

        List<int[]> shuffledOrder = new ArrayList<>(canonicalOrder);
        Collections.shuffle(shuffledOrder, new Random(SEED));

        // Condition A: Production-faithful BiomeProviderThreadLocalMixin mirror
        ChunkHashes[] aSt1 = runSingleThread(canonicalOrder, BiomeMode.PROD_MIRROR);
        ChunkHashes[] aSt2 = runSingleThread(canonicalOrder, BiomeMode.PROD_MIRROR);
        CompareSummary aStRepeat = compare("A_ST1_vs_ST2", aSt1, aSt2);
        assertEquals(0, aStRepeat.sectionsMismatch, "PREREG-FIXED precondition failed: ST1 vs ST2 must have 0 mismatches");
        assertEquals(0, aStRepeat.blocksMismatch, "PREREG-FIXED precondition failed: blocksOnly ST1 vs ST2 must be 0");
        assertEquals(0, aStRepeat.blockLightMismatch, "PREREG-FIXED precondition failed: blockLight ST1 vs ST2 must be 0");
        assertEquals(0, aStRepeat.skyLightMismatch, "PREREG-FIXED precondition failed: skyLight ST1 vs ST2 must be 0");

        ChunkHashes[] aStRev = runSingleThread(reverseOrder, BiomeMode.PROD_MIRROR);
        ChunkHashes[] aPar1 = runParallel(canonicalOrder, BiomeMode.PROD_MIRROR, WORKERS);
        ChunkHashes[] aPar2 = runParallel(shuffledOrder, BiomeMode.PROD_MIRROR, WORKERS);

        compare("A_ST_REV_vs_ST1", aStRev, aSt1);
        compare("A_PAR1_vs_ST1", aPar1, aSt1);
        compare("A_PAR2_vs_ST1", aPar2, aSt1);
        compare("A_PAR1_vs_PAR2", aPar1, aPar2);

        // Condition B: Fully thread-local BiomeProvider (isolates MapGenStructure/skylight from BiomeProvider races)
        ChunkHashes[] bSt1 = runSingleThread(canonicalOrder, BiomeMode.FULL_TL);
        compare("B_ST1_vs_A_ST1", bSt1, aSt1);
        ChunkHashes[] bPar1 = runParallel(canonicalOrder, BiomeMode.FULL_TL, WORKERS);
        ChunkHashes[] bPar2 = runParallel(shuffledOrder, BiomeMode.FULL_TL, WORKERS);

        compare("B_PAR1_vs_B_ST1", bPar1, bSt1);
        compare("B_PAR2_vs_B_ST1", bPar2, bSt1);
        compare("B_PAR1_vs_B_PAR2", bPar1, bPar2);

        // Write full per-chunk CSV
        Path csvPath = Paths.get(System.getProperty("sc0451.csvOut", "build/sc-0451-splithash.csv"));
        if (csvPath.getParent() != null) {
            Files.createDirectories(csvPath.getParent());
        }
        writeCsv(csvPath, aSt1, aSt2, aStRev, aPar1, aPar2, bSt1, bPar1, bPar2);
        System.out.println("CSV_WRITTEN=" + csvPath.toAbsolutePath());
    }

    @Test
    void diagnosticIntCacheIsolatedSplitHash() throws Exception {
        List<int[]> canonicalOrder = new ArrayList<>(TOTAL);
        for (int cx = X_MIN; cx <= X_MAX; cx++) {
            for (int cz = Z_MIN; cz <= Z_MAX; cz++) {
                canonicalOrder.add(new int[]{cx, cz});
            }
        }
        List<int[]> shuffledOrder = new ArrayList<>(canonicalOrder);
        Collections.shuffle(shuffledOrder, new Random(SEED));

        ChunkHashes[] cSt1 = runSingleThread(canonicalOrder, BiomeMode.INTCACHE_SAFE_TL);
        ChunkHashes[] cSt2 = runSingleThread(canonicalOrder, BiomeMode.INTCACHE_SAFE_TL);
        CompareSummary cStRepeat = compare("C_ST1_vs_ST2", cSt1, cSt2);
        assertEquals(0, cStRepeat.sectionsMismatch, "C_ST1_vs_ST2 must be 0");

        ChunkHashes[] cPar1 = runParallel(canonicalOrder, BiomeMode.INTCACHE_SAFE_TL, WORKERS);
        ChunkHashes[] cPar2 = runParallel(shuffledOrder, BiomeMode.INTCACHE_SAFE_TL, WORKERS);
        CompareSummary cPar1VsSt1 = compare("C_PAR1_vs_C_ST1", cPar1, cSt1);
        CompareSummary cPar2VsSt1 = compare("C_PAR2_vs_C_ST1", cPar2, cSt1);
        CompareSummary cPar1VsPar2 = compare("C_PAR1_vs_C_PAR2", cPar1, cPar2);

        assertEquals(0, cPar1VsSt1.sectionsMismatch, "C_PAR1_vs_C_ST1 sections must be 0");
        assertEquals(0, cPar1VsSt1.blocksMismatch, "C_PAR1_vs_C_ST1 blocksOnly must be 0");
        assertEquals(0, cPar2VsSt1.sectionsMismatch, "C_PAR2_vs_C_ST1 sections must be 0");
        assertEquals(0, cPar2VsSt1.blocksMismatch, "C_PAR2_vs_C_ST1 blocksOnly must be 0");
        assertEquals(0, cPar1VsPar2.sectionsMismatch, "C_PAR1_vs_C_PAR2 sections must be 0");
        assertEquals(0, cPar1VsPar2.blocksMismatch, "C_PAR1_vs_C_PAR2 blocksOnly must be 0");
    }

    @Test
    void statefulBiomesSurfaceDirectMatchesVanillaWithoutSingletonMutation() throws Exception {
        World world = createStubWorld(SEED, BiomeMode.INTCACHE_SAFE_TL);
        dev.superchunk.worldgen.detailsimpl.surface.SurfaceSystemFast.ensureMesaBiomesInitialized(SEED);

        Biome[] biomes = {
                net.minecraft.init.Biomes.MUTATED_SAVANNA,
                net.minecraft.init.Biomes.MUTATED_SAVANNA_ROCK,
                net.minecraft.init.Biomes.EXTREME_HILLS,
                net.minecraft.init.Biomes.EXTREME_HILLS_WITH_TREES,
                net.minecraft.init.Biomes.MUTATED_EXTREME_HILLS,
                net.minecraft.init.Biomes.TAIGA,
                net.minecraft.init.Biomes.REDWOOD_TAIGA,
                net.minecraft.init.Biomes.MUTATED_REDWOOD_TAIGA,
                net.minecraft.init.Biomes.MESA,
                net.minecraft.init.Biomes.MUTATED_MESA
        };
        double[] noiseVals = {-2.5, -1.0, -0.95, -0.5, 0.0, 1.0, 1.75, 2.0, 2.5};

        for (Biome biome : biomes) {
            net.minecraft.block.state.IBlockState origTop = biome.topBlock;
            net.minecraft.block.state.IBlockState origFiller = biome.fillerBlock;

            net.minecraft.world.chunk.ChunkPrimer fastPrimer = new net.minecraft.world.chunk.ChunkPrimer();
            net.minecraft.world.chunk.ChunkPrimer refPrimer = new net.minecraft.world.chunk.ChunkPrimer();
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    for (int y = 0; y < 70; y++) {
                        fastPrimer.setBlockState(x, y, z, net.minecraft.init.Blocks.STONE.getDefaultState());
                        refPrimer.setBlockState(x, y, z, net.minecraft.init.Blocks.STONE.getDefaultState());
                    }
                }
            }

            Biome[] grid = new Biome[256];
            double[] depth = new double[256];
            for (int i = 0; i < 256; i++) {
                grid[i] = biome;
                depth[i] = noiseVals[i % noiseVals.length];
            }

            char[] fastData = FastChunkBuilder.primerData(fastPrimer);
            dev.superchunk.worldgen.detailsimpl.surface.SurfaceSystemFast.replaceColumnsDirect(
                    world, new Random(SEED + Biome.getIdForBiome(biome)), fastPrimer, fastData, grid, depth, 10, 20);

            // Fast path must never mutate singleton topBlock/fillerBlock.
            assertEquals(origTop, biome.topBlock, "topBlock mutated for " + biome.getBiomeName());
            assertEquals(origFiller, biome.fillerBlock, "fillerBlock mutated for " + biome.getBiomeName());

            Random refRand = new Random(SEED + Biome.getIdForBiome(biome));
            for (int i = 0; i < 16; i++) {
                for (int j = 0; j < 16; j++) {
                    biome.genTerrainBlocks(world, refRand, refPrimer, 10 * 16 + i, 20 * 16 + j, depth[j + i * 16]);
                }
            }
            // Restore singleton defaults after vanilla reference call.
            biome.topBlock = origTop;
            biome.fillerBlock = origFiller;

            char[] refData = FastChunkBuilder.primerData(refPrimer);
            org.junit.jupiter.api.Assertions.assertArrayEquals(
                    refData, fastData, "Bit-exact mismatch for biome " + biome.getBiomeName());
        }
    }

    private static int indexOf(int cx, int cz) {
        return (cx - X_MIN) * SIDE + (cz - Z_MIN);
    }

    private static ChunkHashes[] runSingleThread(List<int[]> order, BiomeMode mode) {
        World world = createStubWorld(SEED, mode);
        ChunkGeneratorOverworld base = new ChunkGeneratorOverworld(
                world, SEED, true, world.getWorldInfo().getGeneratorOptions());
        ParallelOverworldGenerator par = ParallelOverworldGenerator.tryCreate(base);
        assertNotNull(par, "ParallelOverworldGenerator.tryCreate returned null");

        ChunkHashes[] out = new ChunkHashes[TOTAL];
        for (int[] coord : order) {
            int cx = coord[0], cz = coord[1];
            Chunk c = par.generateChunk(cx, cz);
            out[indexOf(cx, cz)] = hashChunk(cx, cz, c);
        }
        return out;
    }

    private static ChunkHashes[] runParallel(List<int[]> order, BiomeMode mode, int threads) throws Exception {
        World world = createStubWorld(SEED, mode);
        ChunkGeneratorOverworld base = new ChunkGeneratorOverworld(
                world, SEED, true, world.getWorldInfo().getGeneratorOptions());
        ParallelOverworldGenerator par = ParallelOverworldGenerator.tryCreate(base);
        assertNotNull(par, "ParallelOverworldGenerator.tryCreate returned null");

        ChunkHashes[] out = new ChunkHashes[TOTAL];
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>(order.size());
        try {
            for (int[] coord : order) {
                final int cx = coord[0], cz = coord[1];
                futures.add(pool.submit(() -> {
                    try {
                        startGate.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(e);
                    }
                    Chunk c = par.generateChunk(cx, cz);
                    out[indexOf(cx, cz)] = hashChunk(cx, cz, c);
                }));
            }
            startGate.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }
        return out;
    }

    private static ChunkHashes hashChunk(int cx, int cz, Chunk c) {
        return new ChunkHashes(
                cx, cz,
                TerrBaseSplitHash.sectionsHash(c),
                TerrBaseSplitHash.blocksOnlyHash(c),
                TerrBaseSplitHash.blockLightHash(c),
                TerrBaseSplitHash.skyLightHash(c));
    }

    private static final class CompareSummary {
        int sectionsMismatch;
        int blocksMismatch;
        int blockLightMismatch;
        int skyLightMismatch;
        int blocksOnlyNoSky;
        int skyOnlyNoBlocks;
        int bothBlocksAndSky;
        final List<String> sampleCoords = new ArrayList<>();
    }

    private static CompareSummary compare(String label, ChunkHashes[] lhs, ChunkHashes[] rhs) {
        CompareSummary s = new CompareSummary();
        for (int i = 0; i < TOTAL; i++) {
            ChunkHashes a = lhs[i];
            ChunkHashes b = rhs[i];
            boolean secDiff = a.sections != b.sections;
            boolean blkDiff = a.blocks != b.blocks;
            boolean blDiff = a.blockLight != b.blockLight;
            boolean skyDiff = a.skyLight != b.skyLight;
            if (secDiff) s.sectionsMismatch++;
            if (blkDiff) s.blocksMismatch++;
            if (blDiff) s.blockLightMismatch++;
            if (skyDiff) s.skyLightMismatch++;
            if (blkDiff && !skyDiff) s.blocksOnlyNoSky++;
            if (skyDiff && !blkDiff) s.skyOnlyNoBlocks++;
            if (blkDiff && skyDiff) s.bothBlocksAndSky++;
            if ((secDiff || blkDiff || blDiff || skyDiff) && s.sampleCoords.size() < 20) {
                s.sampleCoords.add("(" + a.cx + "," + a.cz + ":b=" + (blkDiff ? 1 : 0)
                        + ",s=" + (skyDiff ? 1 : 0) + ",bl=" + (blDiff ? 1 : 0) + ")");
            }
        }
        boolean skySubsetOfBlocks = s.skyOnlyNoBlocks == 0;
        System.out.printf(
                "SPLIT_RESULT label=%s total=%d sections=%d blocksOnly=%d blockLight=%d skyLight=%d " +
                        "blocksOnlyNoSky=%d skyOnlyNoBlocks=%d both=%d skySubsetOfBlocks=%s samples=%s%n",
                label, TOTAL, s.sectionsMismatch, s.blocksMismatch, s.blockLightMismatch, s.skyLightMismatch,
                s.blocksOnlyNoSky, s.skyOnlyNoBlocks, s.bothBlocksAndSky, skySubsetOfBlocks, s.sampleCoords);
        return s;
    }

    private static void writeCsv(Path path,
                                 ChunkHashes[] aSt1, ChunkHashes[] aSt2, ChunkHashes[] aStRev,
                                 ChunkHashes[] aPar1, ChunkHashes[] aPar2,
                                 ChunkHashes[] bSt1, ChunkHashes[] bPar1, ChunkHashes[] bPar2) throws IOException {
        try (BufferedWriter w = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
            w.write("cx,cz,aSt1_sec,aSt1_blk,aSt1_sky,aSt1_bl," +
                    "aSt2_sec,aSt2_blk,aSt2_sky," +
                    "aStRev_sec,aStRev_blk,aStRev_sky," +
                    "aPar1_sec,aPar1_blk,aPar1_sky,aPar1_bl," +
                    "aPar2_sec,aPar2_blk,aPar2_sky,aPar2_bl," +
                    "bSt1_sec,bSt1_blk,bSt1_sky," +
                    "bPar1_sec,bPar1_blk,bPar1_sky," +
                    "bPar2_sec,bPar2_blk,bPar2_sky\n");
            for (int i = 0; i < TOTAL; i++) {
                w.write(String.format(
                        "%d,%d,%016x,%016x,%016x,%016x,%016x,%016x,%016x,%016x,%016x,%016x," +
                                "%016x,%016x,%016x,%016x,%016x,%016x,%016x,%016x," +
                                "%016x,%016x,%016x,%016x,%016x,%016x,%016x,%016x,%016x%n",
                        aSt1[i].cx, aSt1[i].cz,
                        aSt1[i].sections, aSt1[i].blocks, aSt1[i].skyLight, aSt1[i].blockLight,
                        aSt2[i].sections, aSt2[i].blocks, aSt2[i].skyLight,
                        aStRev[i].sections, aStRev[i].blocks, aStRev[i].skyLight,
                        aPar1[i].sections, aPar1[i].blocks, aPar1[i].skyLight, aPar1[i].blockLight,
                        aPar2[i].sections, aPar2[i].blocks, aPar2[i].skyLight, aPar2[i].blockLight,
                        bSt1[i].sections, bSt1[i].blocks, bSt1[i].skyLight,
                        bPar1[i].sections, bPar1[i].blocks, bPar1[i].skyLight,
                        bPar2[i].sections, bPar2[i].blocks, bPar2[i].skyLight));
            }
        }
    }

    private static World createStubWorld(long seed, BiomeMode mode) {
        WorldSettings settings = new WorldSettings(seed, GameType.SURVIVAL, true, false, WorldType.DEFAULT);
        WorldInfo info = new WorldInfo(settings, "sc-0451-split-hash");
        WorldProviderSurface provider = new WorldProviderSurface() {
            private ThreadLocal<BiomeProvider> fullTl;

            @Override
            protected void init() {
                this.hasSkyLight = true;
                if (mode == BiomeMode.PROD_MIRROR) {
                    this.biomeProvider = new ProdMirrorBiomeProvider(this.world.getWorldInfo());
                } else if (mode == BiomeMode.INTCACHE_SAFE_TL) {
                    WorldInfo wi = this.world.getWorldInfo();
                    this.biomeProvider = new SyncIntCacheBiomeProvider(wi);
                    this.fullTl = ThreadLocal.withInitial(() -> new SyncIntCacheBiomeProvider(wi));
                } else {
                    WorldInfo wi = this.world.getWorldInfo();
                    this.biomeProvider = new BiomeProvider(wi);
                    this.fullTl = ThreadLocal.withInitial(() -> new BiomeProvider(wi));
                }
            }

            @Override
            public BiomeProvider getBiomeProvider() {
                if ((mode == BiomeMode.FULL_TL || mode == BiomeMode.INTCACHE_SAFE_TL) && this.fullTl != null) {
                    return this.fullTl.get();
                }
                return super.getBiomeProvider();
            }
        };
        World world = new World((ISaveHandler) null, info, provider, new Profiler(), false) {
            private final MapStorage stubStorage = new MapStorage(null);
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
            protected IChunkProvider createChunkProvider() {
                return null;
            }

            @Override
            protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) {
                return false;
            }
        };
        provider.setWorld(world);
        world.setSeaLevel(63);
        return world;
    }

    /**
     * Exact functional mirror of {@code BiomeProviderThreadLocalMixin} for plain JUnit
     * (without MixinBooter): off-thread calls to {@code getBiomesForGeneration} and
     * {@code getBiomes(..., cacheFlag)} use a per-thread {@link BiomeProvider}, while
     * other methods ({@code areBiomesViable}, {@code getBiome}, {@code findBiomePosition})
     * hit the shared instance just as in Cleanroom production.
     */
    private static final class ProdMirrorBiomeProvider extends BiomeProvider {
        private final WorldInfo worldInfo;
        private final Thread ownerThread;
        private final ThreadLocal<BiomeProvider> workerProvider = new ThreadLocal<>();

        ProdMirrorBiomeProvider(WorldInfo info) {
            super(info);
            this.worldInfo = info;
            this.ownerThread = Thread.currentThread();
        }

        private BiomeProvider localIfOffThread() {
            if (Thread.currentThread() == this.ownerThread) {
                return null;
            }
            BiomeProvider local = this.workerProvider.get();
            if (local == null) {
                local = new BiomeProvider(this.worldInfo);
                this.workerProvider.set(local);
            }
            return local;
        }

        @Override
        public Biome[] getBiomesForGeneration(Biome[] biomes, int x, int z, int width, int height) {
            BiomeProvider local = localIfOffThread();
            if (local != null) {
                return local.getBiomesForGeneration(biomes, x, z, width, height);
            }
            return super.getBiomesForGeneration(biomes, x, z, width, height);
        }

        @Override
        public Biome[] getBiomes(Biome[] listToReuse, int x, int z, int width, int length, boolean cacheFlag) {
            BiomeProvider local = localIfOffThread();
            if (local != null) {
                return local.getBiomes(listToReuse, x, z, width, length, cacheFlag);
            }
            return super.getBiomes(listToReuse, x, z, width, length, cacheFlag);
        }
    }

    /**
     * Emulates {@code IntCacheMixin} safety in plain JUnit (where MixinBooter is absent
     * and vanilla {@code IntCache.resetIntCache()} aliases arrays across concurrent threads).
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
        public net.minecraft.util.math.BlockPos findBiomePosition(int x, int z, int range, List<Biome> biomes, Random random) {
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
    }
}
