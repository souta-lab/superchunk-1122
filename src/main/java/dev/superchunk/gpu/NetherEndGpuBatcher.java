package dev.superchunk.gpu;

import dev.superchunk.gpu.Mc1122OverworldParams.OctaveTables;
import org.apache.logging.log4j.Logger;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;

import static org.lwjgl.system.MemoryUtil.NULL;

/**
 * K-chunk OpenCL batch dispatcher for Minecraft 1.12.2 Nether
 * ({@code ChunkGeneratorHell.prepareHeights}) and End
 * ({@code ChunkGeneratorEnd.setBlocksInChunk}) base terrain, running the
 * {@code mc1122_nether_end_heightmap} / {@code mc1122_nether_end_blocks} kernels.
 *
 * <p>Both generators share the first 40 world-noise octaves (16 lower-limit +
 * 16 upper-limit + 8 main, in constructor order), so one batcher serves both
 * dimensions; the {@code end} flag switches grid geometry (5x17x5 vs 3x33x3),
 * bias semantics (17 shared Nether vertical bias values vs 9 per-column End
 * island heights) and block rules. Any OpenCL failure degrades to the
 * bit-exact Java translation of the same kernels ({@link #runOnCpu}) so
 * worldgen never crashes; the production bridge only routes here when a GPU
 * batcher is ready, mirroring {@link GpuTerrainBatcher}.
 */
public final class NetherEndGpuBatcher implements AutoCloseable {

    private static final Logger LOGGER = OpenCLBackend.LOGGER;

    /** Octaves used by both generators: 16 + 16 + 8. */
    public static final int OCTAVES_USED = 40;
    public static final int NETHER_SIDE = 5;
    public static final int NETHER_HEIGHT = 17;
    public static final int END_SIDE = 3;
    public static final int END_HEIGHT = 33;
    public static final int PRIMER_SIZE = Mc1122OverworldParams.PRIMER_SIZE;

    private final OctaveTables tables;

    private final boolean fp32;
    private CLProgram program;
    private long queue = NULL;
    private long heightmapKernel = NULL;
    private long blocksKernel = NULL;
    private long permsMem = NULL;
    private long coordsMem = NULL;
    private volatile boolean gpuReady = false;
    private volatile boolean closed = false;

    public record BatchResult(
            int chunkCount,
            boolean end,
            double[] densities,
            char[] primers,
            boolean usedGpu,
            long elapsedNanos
    ) {
        public int densitySize() {
            return end ? END_SIDE * END_SIDE * END_HEIGHT : NETHER_SIDE * NETHER_SIDE * NETHER_HEIGHT;
        }
    }

    public NetherEndGpuBatcher(OctaveTables tables) {
        // The kernels only read the first 40 octaves; uploads slice them off,
        // while the table object itself keeps the full 56-octave shape.
        this.tables = tables;
        this.fp32 = OpenCLBackend.isFp32();
        initGpuResources();
    }

    public boolean isGpuReady() {
        return gpuReady && !closed && OpenCLBackend.isAvailable();
    }

    private void initGpuResources() {
        if (!OpenCLBackend.isAvailable()) {
            return;
        }
        try {
            String src = Mc1122KernelSource.loadNetherEndProgramSource();
            String opts = fp32 ? "-DUSE_FP32" : "";
            CLProgram prog = CLProgramCache.getOrBuild(src, opts);
            if (prog == null) {
                LOGGER.warn("Failed to build mc1122_nether_end OpenCL program; using CPU fallback.");
                return;
            }
            this.program = prog;
            this.queue = prog.createQueue();
            this.heightmapKernel = prog.kernel("mc1122_nether_end_heightmap");
            this.blocksKernel = prog.kernel("mc1122_nether_end_blocks");

            ByteBuffer permsBuf = MemoryUtil.memAlloc(OCTAVES_USED * 256);
            try {
                permsBuf.put(tables.perms(), 0, OCTAVES_USED * 256).flip();
                this.permsMem = prog.createInputBuffer(permsBuf);
            } finally {
                MemoryUtil.memFree(permsBuf);
            }

            if (fp32) {
                FloatBuffer coordsBuf = MemoryUtil.memAllocFloat(OCTAVES_USED * 3);
                try {
                    for (int i = 0; i < OCTAVES_USED * 3; i++) {
                        coordsBuf.put((float) tables.coords()[i]);
                    }
                    coordsBuf.flip();
                    this.coordsMem = prog.createInputBuffer(coordsBuf);
                } finally {
                    MemoryUtil.memFree(coordsBuf);
                }
            } else {
                DoubleBuffer coordsBuf = MemoryUtil.memAllocDouble(OCTAVES_USED * 3);
                try {
                    coordsBuf.put(tables.coords(), 0, OCTAVES_USED * 3).flip();
                    this.coordsMem = prog.createInputBuffer(coordsBuf);
                } finally {
                    MemoryUtil.memFree(coordsBuf);
                }
            }

            this.gpuReady = true;
        } catch (Throwable t) {
            LOGGER.warn("NetherEndGpuBatcher GPU init failed; falling back to CPU: {}", t.toString());
            releaseGpuResources();
        }
    }

    /**
     * Generates density grids and raw {@code ChunkPrimer} block arrays for a batch of chunks
     * of one dimension.
     *
     * @param chunkCoords {@code [K * 2]} pairs of {@code (chunkX, chunkZ)}
     * @param end         false for Nether, true for End
     * @param bias        Nether: the 17 vanilla vertical bias values shared by all chunks;
     *                    End: {@code [K * 9]} island heights in x-major (gx, gz) order per chunk
     * @param lavaLevel   Nether lava fill level ({@code world.getSeaLevel() / 2 + 1}); unused for End
     * @param solidStateId  Netherrack (Nether) / End stone (End) block-state id
     * @param fluidStateId  Lava block-state id (Nether only)
     * @param emptyStateId  Id written for the non-terrain state: for the Nether the
     *                      {@code (char) BLOCK_STATE_IDS.get(null)} sentinel vanilla
     *                      stores through {@code ChunkPrimer.setBlockState}, for the
     *                      End the air state id
     */
    public synchronized BatchResult generateBatch(
            int[] chunkCoords, boolean end, double[] bias,
            int lavaLevel, char solidStateId, char fluidStateId, char emptyStateId) {
        long start = System.nanoTime();
        BatchResult gpu = tryGenerateGpuBatch(chunkCoords, end, bias, lavaLevel,
                solidStateId, fluidStateId, emptyStateId);
        return gpu != null ? gpu : runOnCpu(chunkCoords, end, bias, lavaLevel,
                solidStateId, fluidStateId, emptyStateId, start);
    }

    /** Returns null on GPU failure so the caller can fall back. */
    public synchronized BatchResult tryGenerateGpuBatch(
            int[] chunkCoords, boolean end, double[] bias,
            int lavaLevel, char solidStateId, char fluidStateId, char emptyStateId) {
        validate(chunkCoords, end, bias);
        if (!isGpuReady()) {
            return null;
        }
        try {
            return runOnGpu(chunkCoords, end, bias, lavaLevel,
                    solidStateId, fluidStateId, emptyStateId, System.nanoTime());
        } catch (Exception | LinkageError e) {
            LOGGER.warn("GPU Nether/End terrain batch failed ({} chunks, end={}); falling back to CPU: {}",
                    chunkCoords.length / 2, end, e.toString());
            releaseGpuResources();
            return null;
        }
    }

    private static void validate(int[] chunkCoords, boolean end, double[] bias) {
        int numChunks = chunkCoords.length / 2;
        if (numChunks <= 0 || chunkCoords.length != numChunks * 2) {
            throw new IllegalArgumentException("chunkCoords length must be positive and even");
        }
        int expectedBias = end ? numChunks * END_SIDE * END_SIDE : NETHER_HEIGHT;
        if (bias.length != expectedBias) {
            throw new IllegalArgumentException("bias length must be " + expectedBias
                    + " for end=" + end + ", got " + bias.length);
        }
    }

    private BatchResult runOnGpu(
            int[] chunkCoords, boolean end, double[] bias,
            int lavaLevel, char solidStateId, char fluidStateId, char emptyStateId,
            long startNanos) {
        int numChunks = chunkCoords.length / 2;
        int side = end ? END_SIDE : NETHER_SIDE;
        int height = end ? END_HEIGHT : NETHER_HEIGHT;
        int densitySize = side * side * height;

        long coordsInMem = NULL;
        long biasMem = NULL;
        long densityMem = NULL;
        long primersMem = NULL;

        IntBuffer coordsBuf = MemoryUtil.memAllocInt(chunkCoords.length);
        try {
            coordsBuf.put(chunkCoords).flip();
            coordsInMem = program.createInputBuffer(coordsBuf);

            if (fp32) {
                FloatBuffer biasBuf = MemoryUtil.memAllocFloat(bias.length);
                try {
                    for (double v : bias) {
                        biasBuf.put((float) v);
                    }
                    biasBuf.flip();
                    biasMem = program.createInputBuffer(biasBuf);
                } finally {
                    MemoryUtil.memFree(biasBuf);
                }
            } else {
                DoubleBuffer biasBuf = MemoryUtil.memAllocDouble(bias.length);
                try {
                    biasBuf.put(bias).flip();
                    biasMem = program.createInputBuffer(biasBuf);
                } finally {
                    MemoryUtil.memFree(biasBuf);
                }
            }

            long realBytes = fp32 ? Float.BYTES : Double.BYTES;
            densityMem = program.createReadWriteBuffer((long) numChunks * densitySize * realBytes);
            primersMem = program.createOutputBuffer((long) numChunks * PRIMER_SIZE * Short.BYTES);

            int arg = 0;
            program.setArgInt(heightmapKernel, arg++, numChunks);
            program.setArgInt(heightmapKernel, arg++, end ? 1 : 0);
            program.setArgPointer(heightmapKernel, arg++, coordsInMem);
            program.setArgPointer(heightmapKernel, arg++, permsMem);
            program.setArgPointer(heightmapKernel, arg++, coordsMem);
            program.setArgPointer(heightmapKernel, arg++, biasMem);
            program.setArgPointer(heightmapKernel, arg, densityMem);
            program.enqueue1D(queue, heightmapKernel, (long) numChunks * side * side);

            int bArg = 0;
            program.setArgInt(blocksKernel, bArg++, numChunks);
            program.setArgInt(blocksKernel, bArg++, end ? 1 : 0);
            program.setArgPointer(blocksKernel, bArg++, densityMem);
            program.setArgInt(blocksKernel, bArg++, lavaLevel);
            program.setArgShort(blocksKernel, bArg++, (short) solidStateId);
            program.setArgShort(blocksKernel, bArg++, (short) fluidStateId);
            program.setArgShort(blocksKernel, bArg++, (short) emptyStateId);
            program.setArgPointer(blocksKernel, bArg, primersMem);
            program.enqueue1D(queue, blocksKernel,
                    (long) numChunks * (side - 1) * (side - 1) * (height - 1));

            double[] densities = new double[numChunks * densitySize];
            if (fp32) {
                FloatBuffer densityOut = MemoryUtil.memAllocFloat(densities.length);
                try {
                    program.readBuffer(queue, densityMem, densityOut);
                    for (int i = 0; i < densities.length; i++) {
                        densities[i] = densityOut.get(i);
                    }
                } finally {
                    MemoryUtil.memFree(densityOut);
                }
            } else {
                DoubleBuffer densityOut = MemoryUtil.memAllocDouble(densities.length);
                try {
                    program.readBuffer(queue, densityMem, densityOut);
                    densityOut.get(densities);
                } finally {
                    MemoryUtil.memFree(densityOut);
                }
            }

            char[] primers = new char[numChunks * PRIMER_SIZE];
            ShortBuffer primersOut = MemoryUtil.memAllocShort(primers.length);
            try {
                program.readBuffer(queue, primersMem, primersOut);
                for (int i = 0; i < primers.length; i++) {
                    primers[i] = (char) (primersOut.get(i) & 0xFFFF);
                }
            } finally {
                MemoryUtil.memFree(primersOut);
            }

            return new BatchResult(numChunks, end, densities, primers, true,
                    System.nanoTime() - startNanos);
        } finally {
            MemoryUtil.memFree(coordsBuf);
            CLProgram.releaseMem(coordsInMem);
            CLProgram.releaseMem(biasMem);
            CLProgram.releaseMem(densityMem);
            CLProgram.releaseMem(primersMem);
        }
    }

    /**
     * Bit-exact Java translation of the two {@code mc1122_nether_end} kernels, built on
     * {@link Mc1122CpuReference#generateOctaves3D}. Package-private so tests can verify
     * parity against the vanilla generators without an OpenCL device.
     */
    BatchResult runOnCpu(
            int[] chunkCoords, boolean end, double[] bias,
            int lavaLevel, char solidStateId, char fluidStateId, char emptyStateId,
            long startNanos) {
        validate(chunkCoords, end, bias);
        int numChunks = chunkCoords.length / 2;
        int side = end ? END_SIDE : NETHER_SIDE;
        int height = end ? END_HEIGHT : NETHER_HEIGHT;
        int densitySize = side * side * height;
        double[] densities = new double[numChunks * densitySize];
        char[] primers = new char[numChunks * PRIMER_SIZE];

        double mainXZ = end ? 1368.824 / 80.0 : 8.555150000000001;
        double mainY = end ? 4.277575000000001 : 34.2206;
        double limitXZ = end ? 1368.824 : 684.412;
        double limitY = end ? 684.412 : 2053.236;

        for (int c = 0; c < numChunks; c++) {
            int x0 = chunkCoords[c * 2] * (side - 1);
            int z0 = chunkCoords[c * 2 + 1] * (side - 1);
            double[] main = Mc1122CpuReference.generateOctaves3D(
                    tables, 32, 8, x0, 0, z0, side, height, side, mainXZ, mainY, mainXZ);
            double[] lower = Mc1122CpuReference.generateOctaves3D(
                    tables, 0, 16, x0, 0, z0, side, height, side, limitXZ, limitY, limitXZ);
            double[] upper = Mc1122CpuReference.generateOctaves3D(
                    tables, 16, 16, x0, 0, z0, side, height, side, limitXZ, limitY, limitXZ);

            int base = c * densitySize;
            for (int column = 0; column < side * side; column++) {
                for (int y = 0; y < height; y++) {
                    int i = column * height + y;
                    double slide = (main[i] / 10.0 + 1.0) / 2.0;
                    double value = clampedLerp(lower[i] / 512.0, upper[i] / 512.0, slide);
                    if (end) {
                        value = value - 8.0 + bias[c * side * side + column];
                        if (y > 14) {
                            double top = (y - 14) / 64.0;
                            value = value * (1.0 - top) + -3000.0 * top;
                        }
                        if (y < 8) {
                            double bottom = (float) (8 - y) / 7.0f;
                            value = value * (1.0 - bottom) + -30.0 * bottom;
                        }
                    } else {
                        value -= bias[y];
                        if (y > 13) {
                            double top = (float) (y - 13) / 3.0f;
                            value = value * (1.0 - top) + -10.0 * top;
                        }
                    }
                    densities[base + i] = value;
                }
            }
            fillPrimer(densities, base, end, lavaLevel, solidStateId, fluidStateId, emptyStateId,
                    primers, c * PRIMER_SIZE);
        }
        return new BatchResult(numChunks, end, densities, primers, false,
                System.nanoTime() - startNanos);
    }

    /** Java translation of {@code mc1122_nether_end_blocks} for one chunk. */
    private static void fillPrimer(double[] density, int densityBase, boolean end,
            int lavaLevel, char solid, char fluid, char empty,
            char[] primer, int primerBase) {
        int side = end ? END_SIDE : NETHER_SIDE;
        int height = end ? END_HEIGHT : NETHER_HEIGHT;
        int sideCells = side - 1;
        int yCells = height - 1;
        int stepXZ = end ? 8 : 4;
        int stepY = end ? 4 : 8;
        double invXZ = end ? 0.125 : 0.25;
        double invY = end ? 0.25 : 0.125;

        for (int gx = 0; gx < sideCells; gx++) {
            for (int gz = 0; gz < sideCells; gz++) {
                for (int gy = 0; gy < yCells; gy++) {
                    int base = densityBase + (gx * side + gz) * height + gy;
                    int i0 = base, i1 = base + height, i2 = base + side * height, i3 = i2 + height;
                    double a = density[i0], b = density[i1], c = density[i2], d = density[i3];
                    double da = (density[i0 + 1] - a) * invY, db = (density[i1 + 1] - b) * invY;
                    double dc = (density[i2 + 1] - c) * invY, dd = (density[i3 + 1] - d) * invY;
                    for (int y = 0; y < stepY; y++) {
                        double left = a, right = b;
                        double dxLeft = (c - a) * invXZ, dxRight = (d - b) * invXZ;
                        int py = gy * stepY + y;
                        for (int x = 0; x < stepXZ; x++) {
                            double value = left;
                            double dz = (right - left) * invXZ;
                            for (int z = 0; z < stepXZ; z++) {
                                int index = ((gx * stepXZ + x) << 12) | ((gz * stepXZ + z) << 8) | py;
                                primer[primerBase + index] = value > 0.0 ? solid
                                        : (!end && py < lavaLevel ? fluid : empty);
                                value += dz;
                            }
                            left += dxLeft;
                            right += dxRight;
                        }
                        a += da;
                        b += db;
                        c += dc;
                        d += dd;
                    }
                }
            }
        }
    }

    private static double clampedLerp(double lower, double upper, double slide) {
        if (slide < 0.0) {
            return lower;
        }
        return slide > 1.0 ? upper : lower + (upper - lower) * slide;
    }

    private void releaseGpuResources() {
        gpuReady = false;
        CLProgram.releaseMem(permsMem);
        CLProgram.releaseMem(coordsMem);
        permsMem = coordsMem = NULL;
        CLProgram.releaseKernel(heightmapKernel);
        CLProgram.releaseKernel(blocksKernel);
        heightmapKernel = blocksKernel = NULL;
        CLProgram.releaseQueue(queue);
        queue = NULL;
        if (program != null) {
            program.close();
            program = null;
        }
    }

    @Override
    public synchronized void close() {
        if (!closed) {
            closed = true;
            releaseGpuResources();
        }
    }
}
