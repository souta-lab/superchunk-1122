package dev.superchunk.gpu;

import dev.superchunk.gpu.Mc1122OverworldParams.OctaveTables;
import dev.superchunk.gpu.Mc1122OverworldParams.Settings;
import org.apache.logging.log4j.Logger;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;

import static org.lwjgl.system.MemoryUtil.NULL;

/**
 * K-chunk OpenCL batch dispatcher for Minecraft 1.12.2 Overworld terrain generation
 * ({@code generateHeightmap} + {@code setBlocksInChunk}).
 *
 * <p>Uploads the 56-octave world noise tables (15.7 KiB) once per world and reuses them across
 * batches. Any OpenCL failure or unavailable device degrades transparently to
 * {@link Mc1122CpuReference} so worldgen never crashes.
 */
public final class GpuTerrainBatcher implements AutoCloseable {

    private static final Logger LOGGER = OpenCLBackend.LOGGER;

    /**
     * Batch-size thresholds measured 2026-12-05 on Intel UHD Graphics 630 / OpenCL 3.0 NEO
     * (driver 24.35.030872), PC live run {@code ~/junit-direct7.log} (q-superchunk-port-0012):
     * per-chunk p50 was 2.442 ms at K=1 against vanilla 1.710 ms/chunk, first beat vanilla at
     * K=2 (1.155 ms), and bottomed out at K=32 (0.187 ms). A GPU batch smaller than
     * {@link #MIN_EFFICIENT_BATCH_CHUNKS} loses to the CPU path on that device; batching
     * callers should accumulate up to {@link #OPTIMAL_BATCH_CHUNKS}. Full table:
     * docs/SUPERCHUNK-PHASE2B-GPU7-PC-2026-12-05.md.
     */
    public static final int MIN_EFFICIENT_BATCH_CHUNKS = 2;
    public static final int OPTIMAL_BATCH_CHUNKS = 32;

    private final OctaveTables tables;
    private final Settings settings;
    private final float[] biomeWeights;

    private final boolean fp32;
    private CLProgram program;
    private long queue = NULL;
    private long heightmapKernel = NULL;
    private long blocksKernel = NULL;
    private long permsMem = NULL;
    private long coordsMem = NULL;
    private long weightsMem = NULL;
    private volatile boolean gpuReady = false;
    private volatile boolean closed = false;

    public record BatchResult(
            int chunkCount,
            double[] heightMaps,
            char[] primers,
            boolean usedGpu,
            boolean fp32,
            long elapsedNanos
    ) {
    }

    public GpuTerrainBatcher(OctaveTables tables, Settings settings) {
        this.tables = tables;
        this.settings = settings;
        this.biomeWeights = Mc1122OverworldParams.computeBiomeWeights();
        this.fp32 = OpenCLBackend.isFp32();
        initGpuResources();
    }

    public static GpuTerrainBatcher forSeed(long worldSeed, Settings settings) {
        return new GpuTerrainBatcher(OctaveTables.fromWorldSeed(worldSeed), settings);
    }

    public boolean isGpuReady() {
        return gpuReady && !closed && OpenCLBackend.isAvailable();
    }

    private void initGpuResources() {
        if (!OpenCLBackend.isAvailable()) {
            return;
        }
        try {
            String src = Mc1122KernelSource.loadOverworldProgramSource();
            String opts = fp32 ? "-DUSE_FP32" : "";
            CLProgram prog = CLProgramCache.getOrBuild(src, opts);
            if (prog == null) {
                LOGGER.warn("Failed to build mc1122_overworld OpenCL program; using CPU fallback.");
                return;
            }
            this.program = prog;
            this.queue = prog.createQueue();
            this.heightmapKernel = prog.kernel("mc1122_overworld_heightmap");
            this.blocksKernel = prog.kernel("mc1122_overworld_blocks");

            ByteBuffer permsBuf = MemoryUtil.memAlloc(tables.perms().length);
            try {
                permsBuf.put(tables.perms()).flip();
                this.permsMem = prog.createInputBuffer(permsBuf);
            } finally {
                MemoryUtil.memFree(permsBuf);
            }

            if (fp32) {
                FloatBuffer coordsBuf = MemoryUtil.memAllocFloat(tables.coords().length);
                try {
                    for (double v : tables.coords()) {
                        coordsBuf.put((float) v);
                    }
                    coordsBuf.flip();
                    this.coordsMem = prog.createInputBuffer(coordsBuf);
                } finally {
                    MemoryUtil.memFree(coordsBuf);
                }
            } else {
                DoubleBuffer coordsBuf = MemoryUtil.memAllocDouble(tables.coords().length);
                try {
                    coordsBuf.put(tables.coords()).flip();
                    this.coordsMem = prog.createInputBuffer(coordsBuf);
                } finally {
                    MemoryUtil.memFree(coordsBuf);
                }
            }

            FloatBuffer weightsBuf = MemoryUtil.memAllocFloat(biomeWeights.length);
            try {
                weightsBuf.put(biomeWeights).flip();
                this.weightsMem = prog.createInputBuffer(weightsBuf);
            } finally {
                MemoryUtil.memFree(weightsBuf);
            }

            this.gpuReady = true;
        } catch (Throwable t) {
            LOGGER.warn("GpuTerrainBatcher GPU init failed; falling back to CPU: {}", t.toString());
            releaseGpuResources();
        }
    }

    /**
     * Generates Overworld heightmaps and raw stone/ocean {@code ChunkPrimer} block arrays for a
     * batch of {@code K} chunks.
     *
     * @param chunkCoords      {@code [K * 2]} pairs of {@code (chunkX, chunkZ)}
     * @param biomeBaseHeights {@code [K * 100]} 10×10 biome base heights per chunk
     * @param biomeHeightVars  {@code [K * 100]} 10×10 biome height variations per chunk
     * @param stoneStateId     {@code Block.BLOCK_STATE_IDS.get(STONE)}
     * @param oceanStateId     {@code Block.BLOCK_STATE_IDS.get(WATER/LAVA)}
     */
    public synchronized BatchResult generateBatch(
            int[] chunkCoords,
            float[] biomeBaseHeights,
            float[] biomeHeightVars,
            char stoneStateId,
            char oceanStateId) {
        long start = System.nanoTime();
        BatchResult gpu = tryGenerateGpuBatch(chunkCoords, biomeBaseHeights, biomeHeightVars,
                stoneStateId, oceanStateId);
        return gpu != null ? gpu : runOnCpu(chunkCoords.length / 2, chunkCoords,
                biomeBaseHeights, biomeHeightVars, stoneStateId, oceanStateId, start);
    }

    /** Returns null on GPU failure so the game can continue in its own terrain generator. */
    public synchronized BatchResult tryGenerateGpuBatch(
            int[] chunkCoords, float[] biomeBaseHeights, float[] biomeHeightVars,
            char stoneStateId, char oceanStateId) {
        int numChunks = chunkCoords.length / 2;
        if (numChunks <= 0 || chunkCoords.length != numChunks * 2) {
            throw new IllegalArgumentException("chunkCoords length must be positive and even");
        }
        if (biomeBaseHeights.length != numChunks * Mc1122OverworldParams.BIOME_GRID_SIZE
                || biomeHeightVars.length != numChunks * Mc1122OverworldParams.BIOME_GRID_SIZE) {
            throw new IllegalArgumentException("biome arrays must have length numChunks * 100");
        }
        if (!isGpuReady()) {
            return null;
        }

        try {
            return runOnGpu(numChunks, chunkCoords, biomeBaseHeights, biomeHeightVars,
                    stoneStateId, oceanStateId, System.nanoTime());
        } catch (Exception | LinkageError e) {
            LOGGER.warn("GPU terrain batch failed ({} chunks); falling back to CPU: {}",
                    numChunks, e.toString());
            releaseGpuResources();
            return null;
        }
    }

    private BatchResult runOnGpu(
            int numChunks,
            int[] chunkCoords,
            float[] biomeBaseHeights,
            float[] biomeHeightVars,
            char stoneStateId,
            char oceanStateId,
            long startNanos) {
        long coordsInMem = NULL;
        long baseMem = NULL;
        long varMem = NULL;
        long hmMem = NULL;
        long primersMem = NULL;

        IntBuffer coordsBuf = MemoryUtil.memAllocInt(chunkCoords.length);
        FloatBuffer baseBuf = MemoryUtil.memAllocFloat(biomeBaseHeights.length);
        FloatBuffer varBuf = MemoryUtil.memAllocFloat(biomeHeightVars.length);
        try {
            coordsBuf.put(chunkCoords).flip();
            baseBuf.put(biomeBaseHeights).flip();
            varBuf.put(biomeHeightVars).flip();

            coordsInMem = program.createInputBuffer(coordsBuf);
            baseMem = program.createInputBuffer(baseBuf);
            varMem = program.createInputBuffer(varBuf);

            int totalHm = numChunks * Mc1122OverworldParams.HEIGHTMAP_SIZE;
            int totalBlocks = numChunks * Mc1122OverworldParams.PRIMER_SIZE;
            long realBytes = fp32 ? Float.BYTES : Double.BYTES;

            hmMem = program.createReadWriteBuffer((long) totalHm * realBytes);
            primersMem = program.createOutputBuffer((long) totalBlocks * Short.BYTES);

            int arg = 0;
            program.setArgInt(heightmapKernel, arg++, numChunks);
            program.setArgPointer(heightmapKernel, arg++, coordsInMem);
            program.setArgPointer(heightmapKernel, arg++, baseMem);
            program.setArgPointer(heightmapKernel, arg++, varMem);
            program.setArgPointer(heightmapKernel, arg++, weightsMem);
            program.setArgPointer(heightmapKernel, arg++, permsMem);
            program.setArgPointer(heightmapKernel, arg++, coordsMem);
            program.setArgFloat(heightmapKernel, arg++, settings.coordinateScale());
            program.setArgFloat(heightmapKernel, arg++, settings.heightScale());
            program.setArgFloat(heightmapKernel, arg++, settings.upperLimitScale());
            program.setArgFloat(heightmapKernel, arg++, settings.lowerLimitScale());
            program.setArgFloat(heightmapKernel, arg++, settings.depthNoiseScaleX());
            program.setArgFloat(heightmapKernel, arg++, settings.depthNoiseScaleZ());
            program.setArgFloat(heightmapKernel, arg++, settings.mainNoiseScaleX());
            program.setArgFloat(heightmapKernel, arg++, settings.mainNoiseScaleY());
            program.setArgFloat(heightmapKernel, arg++, settings.mainNoiseScaleZ());
            program.setArgFloat(heightmapKernel, arg++, settings.baseSize());
            program.setArgFloat(heightmapKernel, arg++, settings.stretchY());
            program.setArgFloat(heightmapKernel, arg++, settings.biomeDepthWeight());
            program.setArgFloat(heightmapKernel, arg++, settings.biomeDepthOffset());
            program.setArgFloat(heightmapKernel, arg++, settings.biomeScaleWeight());
            program.setArgFloat(heightmapKernel, arg++, settings.biomeScaleOffset());
            program.setArgInt(heightmapKernel, arg++, settings.amplified() ? 1 : 0);
            program.setArgPointer(heightmapKernel, arg, hmMem);

            program.enqueue1D(queue, heightmapKernel, (long) numChunks * 25L);

            int bArg = 0;
            program.setArgInt(blocksKernel, bArg++, numChunks);
            program.setArgPointer(blocksKernel, bArg++, hmMem);
            program.setArgInt(blocksKernel, bArg++, settings.seaLevel());
            program.setArgShort(blocksKernel, bArg++, (short) stoneStateId);
            program.setArgShort(blocksKernel, bArg++, (short) oceanStateId);
            program.setArgPointer(blocksKernel, bArg, primersMem);

            program.enqueue1D(queue, blocksKernel, (long) numChunks * 512L);

            double[] heightMaps = new double[totalHm];
            if (fp32) {
                FloatBuffer hmOut = MemoryUtil.memAllocFloat(totalHm);
                try {
                    program.readBuffer(queue, hmMem, hmOut);
                    for (int i = 0; i < totalHm; i++) {
                        heightMaps[i] = hmOut.get(i);
                    }
                } finally {
                    MemoryUtil.memFree(hmOut);
                }
            } else {
                DoubleBuffer hmOut = MemoryUtil.memAllocDouble(totalHm);
                try {
                    program.readBuffer(queue, hmMem, hmOut);
                    hmOut.get(heightMaps);
                } finally {
                    MemoryUtil.memFree(hmOut);
                }
            }

            char[] primers = new char[totalBlocks];
            ShortBuffer primersOut = MemoryUtil.memAllocShort(totalBlocks);
            try {
                program.readBuffer(queue, primersMem, primersOut);
                for (int i = 0; i < totalBlocks; i++) {
                    primers[i] = (char) (primersOut.get(i) & 0xFFFF);
                }
            } finally {
                MemoryUtil.memFree(primersOut);
            }

            return new BatchResult(numChunks, heightMaps, primers, true, fp32, System.nanoTime() - startNanos);
        } finally {
            MemoryUtil.memFree(coordsBuf);
            MemoryUtil.memFree(baseBuf);
            MemoryUtil.memFree(varBuf);
            CLProgram.releaseMem(coordsInMem);
            CLProgram.releaseMem(baseMem);
            CLProgram.releaseMem(varMem);
            CLProgram.releaseMem(hmMem);
            CLProgram.releaseMem(primersMem);
        }
    }

    private BatchResult runOnCpu(
            int numChunks,
            int[] chunkCoords,
            float[] biomeBaseHeights,
            float[] biomeHeightVars,
            char stoneStateId,
            char oceanStateId,
            long startNanos) {
        double[] heightMaps = new double[numChunks * Mc1122OverworldParams.HEIGHTMAP_SIZE];
        char[] primers = new char[numChunks * Mc1122OverworldParams.PRIMER_SIZE];

        for (int c = 0; c < numChunks; c++) {
            double[] hm = Mc1122CpuReference.generateHeightmap(
                    tables, settings, biomeWeights,
                    chunkCoords[c * 2], chunkCoords[c * 2 + 1],
                    biomeBaseHeights, biomeHeightVars, c * Mc1122OverworldParams.BIOME_GRID_SIZE);
            System.arraycopy(hm, 0, heightMaps, c * Mc1122OverworldParams.HEIGHTMAP_SIZE, hm.length);
            Mc1122CpuReference.setBlocksInChunk(
                    hm, settings.seaLevel(), stoneStateId, oceanStateId,
                    primers, c * Mc1122OverworldParams.PRIMER_SIZE);
        }

        return new BatchResult(numChunks, heightMaps, primers, false, false, System.nanoTime() - startNanos);
    }

    private void releaseGpuResources() {
        gpuReady = false;
        CLProgram.releaseMem(permsMem);
        CLProgram.releaseMem(coordsMem);
        CLProgram.releaseMem(weightsMem);
        permsMem = coordsMem = weightsMem = NULL;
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
