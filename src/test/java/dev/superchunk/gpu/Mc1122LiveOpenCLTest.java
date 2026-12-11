package dev.superchunk.gpu;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.config.SuperChunkConfig;
import dev.superchunk.gpu.Mc1122OverworldParams.OctaveTables;
import dev.superchunk.worldgen.FastChunkBuilder;
import net.minecraft.block.Block;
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
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import net.minecraft.world.gen.NoiseGeneratorOctaves;
import net.minecraft.world.storage.WorldInfo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.BufferUtils;

import java.lang.reflect.Field;
import java.nio.DoubleBuffer;
import java.nio.ShortBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Random;

import static dev.superchunk.gpu.Mc1122OverworldParams.PRIMER_SIZE;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class Mc1122LiveOpenCLTest {
    private static final long SEED = -4172144997902289642L;
    private static final int CHUNKS = 128;
    @TempDir Path cache;

    @BeforeEach
    void initOpenCL() {
        CLProgramCache.setCacheDir(cache);
        OpenCLBackend.init(new GpuConfig(true, FpMode.FP64,
                System.getProperty("superchunk.test.deviceFilter", ""), 32, 0, 8, 250, 64));
        if (Boolean.getBoolean("superchunk.test.requireOpenCL")) {
            assertTrue(OpenCLBackend.isAvailable(), "required fp64 OpenCL device unavailable");
        }
        assumeTrue(OpenCLBackend.isAvailable(), "no fp64 OpenCL device");
        System.out.println(OpenCLBackend.getDevice().describe());
        Bootstrap.register();
    }

    @AfterEach
    void closeOpenCL() {
        OverworldGpuTerrain.shutdown();
        OpenCLBackend.shutdown();
        CLProgramCache.setCacheDir(Path.of("config", "superchunk-gpu-cache"));
    }

    @Test
    void overworldBridgeMatchesVanillaPrimerAndHeightMap() throws Exception {
        Field config = field(SuperChunkMod.class, "config");
        SuperChunkConfig original = SuperChunkMod.config();
        Properties enabled = new Properties();
        enabled.setProperty("gpu.enabled", "true");
        config.set(null, SuperChunkConfig.fromProperties(enabled));
        try {
            compareOverworld(WorldType.DEFAULT, "");
            compareOverworld(WorldType.AMPLIFIED, """
                    {"useLavaOceans":true,"seaLevel":81,"coordinateScale":597.5,
                     "mainNoiseScaleX":73.0,"biomeDepthWeight":1.17,"biomeScaleOffset":0.15}
                    """);
        } finally {
            config.set(null, original);
        }
    }

    private static void compareOverworld(WorldType type, String options) throws Exception {
        TestWorld world = new TestWorld(type);
        ChunkGeneratorOverworld generator = new ChunkGeneratorOverworld(world, SEED, false, options);
        double[] heightMap = (double[]) field(ChunkGeneratorOverworld.class, "heightMap").get(generator);
        int[] coordinates = coordinates();
        long[] vanilla = new long[CHUNKS];
        // K=1 tryGenerate is bypassed to vanilla CPU by design (q-0073:
        // pending < MIN_EFFICIENT_BATCH_CHUNKS=2 never dispatches), so the
        // bridge is verified through the production batch path instead:
        // batchPrefetchTerrain dispatches one generateBatch per group and
        // tryGenerate consumes each precomputed slice. Coordinates are
        // duplicate-free (fixed seed), so precomputed keys cannot collide.
        java.util.Set<Long> unique = new HashSet<>();
        for (int i = 0; i < CHUNKS; i++) {
            assertTrue(unique.add(OverworldGpuTerrain.chunkKey(coordinates[i * 2], coordinates[i * 2 + 1])),
                    "duplicate coordinate would collide in the precomputed map");
        }
        int batchSize = 32;
        long openclNanos = 0;
        for (int base = 0; base < CHUNKS; base += batchSize) {
            int n = Math.min(batchSize, CHUNKS - base);
            ChunkPrimer[] expected = new ChunkPrimer[n];
            double[][] expectedDensity = new double[n][];
            List<int[]> positions = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                int x = coordinates[(base + i) * 2], z = coordinates[(base + i) * 2 + 1];
                positions.add(new int[]{x, z});
                expected[i] = new ChunkPrimer();
                // The public method must preserve pre-existing states in positions it leaves untouched.
                expected[i].setBlockState(3, 255, 7, Blocks.BEDROCK.getDefaultState());
                long start = System.nanoTime();
                generator.setBlocksInChunk(x, z, expected[i]);
                vanilla[base + i] = System.nanoTime() - start;
                expectedDensity[i] = heightMap.clone();
            }
            long start = System.nanoTime();
            // Production shape: prefetch + consume under the generator genLock.
            OverworldGpuTerrain.setGenLockHeld(true);
            try {
                assertTrue(OverworldGpuTerrain.batchPrefetchTerrain(generator, positions),
                        "Overworld batch prefetch fell back to CPU");
                assertEquals(n, OverworldGpuTerrain.precomputedSize(),
                        "batchLimit must not silently store a partial batch");
                for (int i = 0; i < n; i++) {
                    int x = positions.get(i)[0], z = positions.get(i)[1];
                    ChunkPrimer actual = new ChunkPrimer();
                    actual.setBlockState(3, 255, 7, Blocks.BEDROCK.getDefaultState());
                    assertTrue(OverworldGpuTerrain.tryGenerate(generator, x, z, actual),
                            "Overworld precomputed slice missing at " + x + "," + z);
                    compareDensity(expectedDensity[i], heightMap, type + " " + x + "," + z);
                    assertArrayEquals(FastChunkBuilder.primerData(expected[i]), FastChunkBuilder.primerData(actual),
                            type + " primer at " + x + "," + z);
                }
            } finally {
                OverworldGpuTerrain.setGenLockHeld(false);
                OverworldGpuTerrain.clearPrecomputed();
            }
            openclNanos += System.nanoTime() - start;
        }
        Arrays.sort(vanilla);
        System.out.printf(Locale.ROOT,
                "%s K=%d batches: %d chunks / %d density / %d blocks, exact; vanilla p50 %.3f ms p95 %.3f ms; "
                        + "OpenCL batch+consume %.3f ms/chunk%n",
                type.getName(), batchSize, CHUNKS, CHUNKS * heightMap.length, CHUNKS * PRIMER_SIZE,
                vanilla[CHUNKS / 2] / 1e6, vanilla[CHUNKS * 95 / 100] / 1e6,
                openclNanos / 1e6 / CHUNKS);
        generator.depthNoise = new NoiseGeneratorOctaves(new Random(SEED), 16) { };
        assertFalse(OverworldGpuTerrain.tryGenerate(generator, 0, 0, new ChunkPrimer()),
                "replacement noise subclass must run through vanilla");
        OverworldGpuTerrain.unload(world);
    }

    @Test
    void netherAndEndKernelsMatchVanillaDensityAndPrimer() throws Exception {
        long builds = CLProgramCache.builds();
        long diskHits = CLProgramCache.diskHits();
        String source = Mc1122KernelSource.loadNetherEndProgramSource();
        long start = System.nanoTime();
        try (CLProgram program = CLProgramCache.getOrBuild(source, "")) {
            assertNotNull(program, "Nether/End OpenCL build failed");
            System.out.printf(Locale.ROOT, "Nether/End source build + cache write %.3f ms%n",
                    (System.nanoTime() - start) / 1e6);
            compareDimension(program, false);
            compareDimension(program, true);
        }
        assertEquals(builds + 1, CLProgramCache.builds());
        CLProgramCache.clearMemory();
        start = System.nanoTime();
        try (CLProgram fromDisk = CLProgramCache.getOrBuild(source, "")) {
            assertNotNull(fromDisk);
            System.out.printf(Locale.ROOT, "Nether/End disk binary load %.3f ms (disk hits +%d)%n",
                    (System.nanoTime() - start) / 1e6, CLProgramCache.diskHits() - diskHits);
        }
    }

    private static void compareDimension(CLProgram program, boolean end) throws Exception {
        int side = end ? 3 : 5;
        int height = end ? 33 : 17;
        int samples = side * side * height;
        TestWorld world = new TestWorld(WorldType.DEFAULT);
        ChunkGeneratorEnd endGenerator = end ? new ChunkGeneratorEnd(world, false, SEED, BlockPos.ORIGIN) : null;
        ChunkGeneratorHell nether = end ? null : new ChunkGeneratorHell(world, false, SEED);
        var islandHeight = ChunkGeneratorEnd.class.getDeclaredMethod(
                "getIslandHeightValue", int.class, int.class, int.class, int.class);
        islandHeight.setAccessible(true);
        Field vanillaDensity = field(end ? ChunkGeneratorEnd.class : ChunkGeneratorHell.class, "buffer");
        char solid = (char) Block.BLOCK_STATE_IDS.get((end ? Blocks.END_STONE : Blocks.NETHERRACK).getDefaultState());
        char fluid = (char) Block.BLOCK_STATE_IDS.get(Blocks.LAVA.getDefaultState());
        char empty = (char) Block.BLOCK_STATE_IDS.get(end ? Blocks.AIR.getDefaultState() : null);
        int lavaLevel = world.getSeaLevel() / 2 + 1;
        int[] coords = coordinates();
        DoubleBuffer bias = BufferUtils.createDoubleBuffer(end ? CHUNKS * side * side : height);
        long cpuNanos = 0, biasNanos = 0;
        if (!end) {
            for (int y = 0; y < height; y++) {
                double v = Math.cos(y * Math.PI * 6.0D / height) * 2.0D;
                double edge = 4.0D - Math.min(y, height - 1 - y);
                bias.put(edge > 0 ? v - edge * edge * edge * 10.0D : v);
            }
        }
        double[][] wantedDensity = new double[CHUNKS][];
        char[][] wantedBlocks = new char[CHUNKS][];
        for (int c = 0; c < CHUNKS; c++) {
            int x = coords[c * 2], z = coords[c * 2 + 1];
            ChunkPrimer primer = new ChunkPrimer();
            long start = System.nanoTime();
            if (end) endGenerator.setBlocksInChunk(x, z, primer);
            else nether.prepareHeights(x, z, primer);
            cpuNanos += System.nanoTime() - start;
            wantedDensity[c] = ((double[]) vanillaDensity.get(end ? endGenerator : nether)).clone();
            wantedBlocks[c] = FastChunkBuilder.primerData(primer);
            if (end) {
                start = System.nanoTime();
                for (int gx = 0; gx < side; gx++) {
                    for (int gz = 0; gz < side; gz++) {
                        bias.put((float) islandHeight.invoke(endGenerator, x, z, gx, gz));
                    }
                }
                biasNanos += System.nanoTime() - start;
            }
        }
        bias.flip();

        OctaveTables tables = OctaveTables.fromWorldSeed(SEED); // First 40 entries match both constructors.
        var chunkCoords = BufferUtils.createIntBuffer(coords.length).put(coords).flip();
        var perms = BufferUtils.createByteBuffer(40 * 256).put(tables.perms(), 0, 40 * 256).flip();
        var offsets = BufferUtils.createDoubleBuffer(40 * 3).put(tables.coords(), 0, 40 * 3).flip();
        DoubleBuffer density = BufferUtils.createDoubleBuffer(CHUNKS * samples);
        ShortBuffer blocks = BufferUtils.createShortBuffer(CHUNKS * PRIMER_SIZE);
        long[] memory = new long[6];
        long heightKernel = 0, blockKernel = 0;
        long[] dispatch = new long[6];
        try {
            heightKernel = program.kernel("mc1122_nether_end_heightmap");
            blockKernel = program.kernel("mc1122_nether_end_blocks");
            long queue = OpenCLBackend.getCommandQueue();
            memory[0] = program.createInputBuffer(chunkCoords);
            memory[1] = program.createInputBuffer(perms);
            memory[2] = program.createInputBuffer(offsets);
            memory[3] = program.createInputBuffer(bias);
            memory[4] = program.createReadWriteBuffer((long) density.capacity() * Double.BYTES);
            memory[5] = program.createOutputBuffer((long) blocks.capacity() * Short.BYTES);
            program.setArgInt(heightKernel, 0, CHUNKS);
            program.setArgInt(heightKernel, 1, end ? 1 : 0);
            for (int i = 0; i < 5; i++) program.setArgPointer(heightKernel, i + 2, memory[i]);
            program.setArgInt(blockKernel, 0, CHUNKS);
            program.setArgInt(blockKernel, 1, end ? 1 : 0);
            program.setArgPointer(blockKernel, 2, memory[4]);
            program.setArgInt(blockKernel, 3, lavaLevel);
            program.setArgShort(blockKernel, 4, (short) solid);
            program.setArgShort(blockKernel, 5, (short) fluid);
            program.setArgShort(blockKernel, 6, (short) empty);
            program.setArgPointer(blockKernel, 7, memory[5]);

            for (int i = 0; i < dispatch.length; i++) {
                long start = System.nanoTime();
                program.enqueue1D(queue, heightKernel, (long) CHUNKS * side * side);
                program.enqueue1D(queue, blockKernel, (long) CHUNKS * (side - 1) * (side - 1) * (height - 1));
                program.readBuffer(queue, memory[4], density);
                program.readBuffer(queue, memory[5], blocks);
                dispatch[i] = System.nanoTime() - start;
            }
        } finally {
            for (long address : memory) CLProgram.releaseMem(address);
            CLProgram.releaseKernel(heightKernel);
            CLProgram.releaseKernel(blockKernel);
        }
        String dimension = end ? "End" : "Nether";
        double[] gotDensity = new double[samples];
        char[] gotBlocks = new char[PRIMER_SIZE];
        for (int c = 0; c < CHUNKS; c++) {
            density.get(gotDensity);
            for (int i = 0; i < gotBlocks.length; i++) gotBlocks[i] = (char) blocks.get();
            compareDensity(wantedDensity[c], gotDensity, dimension + " chunk " + c);
            assertArrayEquals(wantedBlocks[c], gotBlocks, dimension + " primer at chunk " + c);
        }
        double firstMs = dispatch[0] / 1e6;
        Arrays.sort(dispatch, 1, dispatch.length);
        System.out.printf(Locale.ROOT,
                "%s K=%d: %d density / %d blocks, exact; vanilla %.3f ms; End island input %.3f ms; first OpenCL %.3f ms; warm dispatch + readback p50 %.3f ms%n",
                dimension, CHUNKS, CHUNKS * samples, CHUNKS * PRIMER_SIZE, cpuNanos / 1e6,
                biasNanos / 1e6, firstMs, dispatch[3] / 1e6);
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

    private static void compareDensity(double[] expected, double[] actual, String label) {
        assertEquals(expected.length, actual.length);
        for (int i = 0; i < expected.length; i++) {
            long want = Double.doubleToRawLongBits(expected[i]);
            long got = Double.doubleToRawLongBits(actual[i]);
            if (want != got) assertEquals(want, got, label + " density index " + i);
        }
    }

    private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static final class TestWorld extends World {
        TestWorld(WorldType type) {
            super(null, new WorldInfo(new WorldSettings(SEED, GameType.SURVIVAL, false, false, type),
                    "SuperChunk parity"), new WorldProviderSurface(), new Profiler(), false);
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
