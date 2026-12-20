package dev.superchunk.worldgen;

import dev.superchunk.worldgen.detailsimpl.surface.SurfaceSystemFast;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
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
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import net.minecraft.world.gen.ChunkGeneratorSettings;
import net.minecraft.world.gen.MapGenBase;
import net.minecraft.world.gen.NoiseGeneratorPerlin;
import net.minecraft.world.storage.ISaveHandler;
import net.minecraft.world.storage.MapStorage;
import net.minecraft.world.storage.WorldInfo;
import net.minecraft.world.gen.structure.template.TemplateManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.annotation.Nullable;
import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

/**
 * DIAGNOSTIC ONLY — not a registered gate (q-superchunk-port-0465).
 *
 * <p>Stage-by-stage ChunkPrimer column snapshot comparison for the populate
 * gate residual chunks (34,24) and (35,24), seed 2121213 (diagnostic reuse
 * only, same standing as TerrVanillaParityDiagTest; no registered-gate
 * measurement is performed). Both arms are driven stage by stage with the
 * exact component calls production makes, in the same chunk order:
 *
 * <ul>
 *   <li>S0 — after {@code setBlocksInChunk} (raw primer terrain)</li>
 *   <li>S1 — after {@code replaceBiomeBlocks} (vanilla) /
 *       {@code SurfaceSystemFast.tryReplaceBiomeBlocks} (par)</li>
 *   <li>S2 — after {@code MapGenCaves.generate}</li>
 *   <li>S3 — after {@code MapGenRavine.generate}</li>
 * </ul>
 *
 * <p>The first stage at which a column diverges localizes the seat:
 * S0 = primer input column generation, S1 = surface replacement path
 * (including the BiomeSavannaMutated singleton topBlock/fillerBlock side
 * effect, whose cross-arm state is also recorded after S1), S2/S3 = carver
 * reading the singleton field. Structure generation (which runs after the
 * carvers in both arms) and par's structure-start preregistration are
 * excluded symmetrically; neither touches the primer before S3.
 *
 * <p>Full per-column diffs are written to the file named by the system
 * property {@code sc.primer.dump} (default
 * {@code build/primer-diag/dump.txt}).
 */
class PrimerColumnSnapshotDiagTest {

    private static final long SEED = 2121213L;
    private static final int[][] TARGETS = {{34, 24}, {35, 24}};
    private static final int X_MIN = 33, X_MAX = 36, Z_MIN = 23, Z_MAX = 25;
    private static final String[] STAGES = {"S0_primer", "S1_surface", "S2_caves", "S3_ravine"};

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @Test
    void diagPrimerStages() throws Exception {
        File dumpFile = new File(System.getProperty("sc.primer.dump", "build/primer-diag/dump.txt"));
        dumpFile.getParentFile().mkdirs();
        PrintWriter out = new PrintWriter(new FileWriter(dumpFile));
        try {
            // Condition 1: clean singleton defaults (GRASS/DIRT) before each arm
            out.println("=== CONDITION A: CLEAN SINGLETON (savannaMutated.topBlock=GRASS before each arm) ===");
            System.out.println("=== CONDITION A: CLEAN SINGLETON (savannaMutated.topBlock=GRASS before each arm) ===");
            Map<String, Map<String, int[][]>> vanClean = runArm(false, null, out);
            Map<String, Map<String, int[][]>> parClean = runArm(true, null, out);
            reportComparison("CLEAN", vanClean, parClean, out);

            // Condition 2: par starts with savannaMutated.topBlock=COARSE_DIRT
            // (exact residual singleton state left by vanilla after generating window 5..39,-5..29 in PopulateSplitHashTest)
            IBlockState coarseDirt = net.minecraft.init.Blocks.DIRT.getDefaultState()
                    .withProperty(net.minecraft.block.BlockDirt.VARIANT, net.minecraft.block.BlockDirt.DirtType.COARSE_DIRT);
            out.println("=== CONDITION B: POLLUTED SINGLETON (par starts with savannaMutated.topBlock=COARSE_DIRT) ===");
            System.out.println("=== CONDITION B: POLLUTED SINGLETON (par starts with savannaMutated.topBlock=COARSE_DIRT) ===");
            Map<String, Map<String, int[][]>> parPolluted = runArm(true, coarseDirt, out);
            reportComparison("POLLUTED_COARSE_DIRT", vanClean, parPolluted, out);
        } finally {
            out.close();
        }
        System.out.println("PRIMER_DUMP " + dumpFile.getAbsolutePath());
    }

    private static void reportComparison(String cond,
                                         Map<String, Map<String, int[][]>> van,
                                         Map<String, Map<String, int[][]>> par,
                                         PrintWriter out) {
        for (int[] t : TARGETS) {
            String key = t[0] + "," + t[1];
            String firstStage = null;
            int totalDiffCols = 0;
            for (String stage : STAGES) {
                int[][] v = van.get(stage).get(key);
                int[][] p = par.get(stage).get(key);
                int diffCols = 0;
                int diffBlocks = 0;
                StringBuilder colList = new StringBuilder();
                for (int c = 0; c < 256; c++) {
                    if (!java.util.Arrays.equals(v[c], p[c])) {
                        diffCols++;
                        for (int y = 0; y < 256; y++) {
                            if (v[c][y] != p[c][y]) diffBlocks++;
                        }
                        if (colList.length() < 400) {
                            colList.append(String.format(" (lx=%d,lz=%d)", c & 15, c >> 4));
                        }
                        if (stage.equals(firstStage) || firstStage == null) {
                            dumpColumnDiff(out, cond + ":" + stage, t[0], t[1], c, v[c], p[c]);
                        }
                    }
                }
                String msg = String.format("PRIMER_STAGE cond=%s chunk=(%d,%d) stage=%s diffColumns=%d diffBlocks=%d%s",
                        cond, t[0], t[1], stage, diffCols, diffBlocks, diffCols > 0 ? " cols:" + colList : "");
                System.out.println(msg);
                out.println(msg);
                if (diffCols > 0 && firstStage == null) {
                    firstStage = stage;
                }
                if (stage.equals(firstStage)) {
                    totalDiffCols = diffCols;
                }
            }
            String verdict = String.format("PRIMER_VERDICT cond=%s chunk=(%d,%d) firstDivergentStage=%s diffColumnsAtFirst=%d",
                    cond, t[0], t[1], firstStage == null ? "NONE" : firstStage, totalDiffCols);
            System.out.println(verdict);
            out.println(verdict);
        }
    }

    private static void dumpColumnDiff(PrintWriter out, String stage, int cx, int cz, int col, int[] v, int[] p) {
        int lx = col & 15, lz = col >> 4;
        for (int y = 0; y < 256; y++) {
            if (v[y] != p[y]) {
                out.printf("PRIMER_DIFF stage=%s chunk=(%d,%d) local=(%d,%d,%d) vanillaStateId=%d parStateId=%d vanilla=%s par=%s%n",
                        stage, cx, cz, lx, y, lz, v[y], p[y],
                        Block.getStateById(v[y]), Block.getStateById(p[y]));
            }
        }
    }

    /** Runs one arm stage by stage; returns snapshots for target chunks only. */
    private static Map<String, Map<String, int[][]>> runArm(boolean parallel, IBlockState initialSavannaTop, PrintWriter out) throws Exception {
        Map<Long, Chunk> chunks = new HashMap<>();
        World world = createWorld(chunks);
        ChunkGeneratorOverworld vanilla = new ChunkGeneratorOverworld(
                world, SEED, true, world.getWorldInfo().getGeneratorOptions());
        ChunkGeneratorSettings settings = ChunkGeneratorSettings.Factory
                .jsonToFactory(world.getWorldInfo().getGeneratorOptions()).build();

        ChunkGeneratorOverworld gen;
        ParallelOverworldGenerator par = null;
        if (parallel) {
            par = ParallelOverworldGenerator.tryCreate(vanilla);
            org.junit.jupiter.api.Assertions.assertNotNull(par);
            gen = par.workerGenerator();
        } else {
            gen = vanilla;
        }
        Random rand = (Random) field(gen, "rand", "field_185990_i").get(gen);
        MapGenBase cave = (MapGenBase) field(gen, "caveGenerator", "field_186003_v").get(gen);
        MapGenBase ravine = (MapGenBase) field(gen, "ravineGenerator", "field_185979_A").get(gen);
        Field snF = fieldOrNull(gen, "surfaceNoise", "field_185994_m");
        Field dbF = fieldOrNull(gen, "depthBuffer", "field_186002_u");
        NoiseGeneratorPerlin surfaceNoise = snF == null ? null : (NoiseGeneratorPerlin) snF.get(gen);
        double[] depthBuffer = dbF == null ? new double[256] : (double[]) dbF.get(gen);

        Biome savannaMutated = net.minecraft.init.Biomes.MUTATED_SAVANNA;
        Field topF = Biome.class.getDeclaredField("topBlock");
        topF.setAccessible(true);
        Field fillerF = Biome.class.getDeclaredField("fillerBlock");
        fillerF.setAccessible(true);
        if (savannaMutated != null) {
            // Reset singleton before each arm (either constructor default or injected polluted state).
            topF.set(savannaMutated, initialSavannaTop != null ? initialSavannaTop : net.minecraft.init.Blocks.GRASS.getDefaultState());
            fillerF.set(savannaMutated, net.minecraft.init.Blocks.DIRT.getDefaultState());
        }

        Map<String, Map<String, int[][]>> snaps = new HashMap<>();
        for (String s : STAGES) {
            snaps.put(s, new HashMap<>());
        }
        for (int cx = X_MIN; cx <= X_MAX; cx++) {
            for (int cz = Z_MIN; cz <= Z_MAX; cz++) {
                rand.setSeed((long) cx * 341873128712L + (long) cz * 132897987541L);
                ChunkPrimer primer = new ChunkPrimer();
                gen.setBlocksInChunk(cx, cz, primer);
                boolean target = isTarget(cx, cz);
                if (target) {
                    snaps.get(STAGES[0]).put(cx + "," + cz, snapshot(primer));
                }
                Biome[] biomes = world.getBiomeProvider().getBiomes(null, cx * 16, cz * 16, 16, 16);
                boolean fastUsed = false;
                if (parallel && surfaceNoise != null) {
                    double[] updated = SurfaceSystemFast.tryReplaceBiomeBlocks(
                            gen, world, rand, surfaceNoise, depthBuffer, cx, cz, primer, biomes);
                    if (updated != null) {
                        depthBuffer = updated;
                        fastUsed = true;
                    }
                }
                if (!fastUsed) {
                    gen.replaceBiomeBlocks(cx, cz, primer, biomes);
                }
                if (target) {
                    snaps.get(STAGES[1]).put(cx + "," + cz, snapshot(primer));
                    if (savannaMutated != null) {
                        String line = String.format(
                                "FIELD_STATE arm=%s after=S1 chunk=(%d,%d) savannaMutated.topBlock=%s fillerBlock=%s",
                                parallel ? "par" : "vanilla", cx, cz,
                                topF.get(savannaMutated), fillerF.get(savannaMutated));
                        System.out.println(line);
                        out.println(line);
                    }
                }
                if (settings.useCaves) {
                    cave.generate(world, cx, cz, primer);
                }
                if (target) {
                    snaps.get(STAGES[2]).put(cx + "," + cz, snapshot(primer));
                }
                if (settings.useRavines) {
                    ravine.generate(world, cx, cz, primer);
                }
                if (target) {
                    snaps.get(STAGES[3]).put(cx + "," + cz, snapshot(primer));
                }
            }
        }
        return snaps;
    }

    private static boolean isTarget(int cx, int cz) {
        for (int[] t : TARGETS) {
            if (t[0] == cx && t[1] == cz) {
                return true;
            }
        }
        return false;
    }

    private static int[][] snapshot(ChunkPrimer primer) {
        int[][] cols = new int[256][256];
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int[] col = cols[(lz << 4) | lx];
                for (int y = 0; y < 256; y++) {
                    col[y] = Block.getStateId(primer.getBlockState(lx, y, lz));
                }
            }
        }
        return cols;
    }

    private static Biome findSavannaMutated() {
        for (Biome b : net.minecraftforge.fml.common.registry.ForgeRegistries.BIOMES.getValuesCollection()) {
            if (b != null && b.getClass().getSimpleName().equals("BiomeSavannaMutated")) {
                return b;
            }
        }
        return null;
    }

    private static Field field(Object target, String mcp, String srg) throws Exception {
        Field f = fieldOrNull(target, mcp, srg);
        if (f == null) {
            throw new NoSuchFieldException(mcp + "/" + srg);
        }
        return f;
    }

    private static Field fieldOrNull(Object target, String mcp, String srg) {
        Class<?> c = target.getClass();
        while (c != null) {
            for (String name : new String[]{mcp, srg}) {
                try {
                    Field f = c.getDeclaredField(name);
                    f.setAccessible(true);
                    return f;
                } catch (NoSuchFieldException ignored) {
                }
            }
            c = c.getSuperclass();
        }
        return null;
    }

    private static World createWorld(Map<Long, Chunk> chunks) {
        WorldSettings settings = new WorldSettings(SEED, GameType.SURVIVAL, true, false, WorldType.DEFAULT);
        WorldInfo info = new WorldInfo(settings, "sc-0465-primer-diag");
        ISaveHandler saveHandler = new ISaveHandler() {
            private final java.io.File dir =
                    new java.io.File(System.getProperty("java.io.tmpdir"), "sc-primer-gate");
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
                this.biomeProvider = new BiomeProvider(this.world.getWorldInfo());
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
                    return "PrimerDiagStub";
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
        try {
            java.lang.reflect.Method m = World.class.getDeclaredMethod("createChunkProvider");
            m.setAccessible(true);
            IChunkProvider stub = (IChunkProvider) m.invoke(world);
            java.lang.reflect.Field f = World.class.getDeclaredField("chunkProvider");
            f.setAccessible(true);
            if (f.get(world) == null) {
                f.set(world, stub);
            }
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
        return world;
    }

    private static long key(int cx, int cz) {
        return ((long) cx << 32) | (cz & 0xffffffffL);
    }
}
