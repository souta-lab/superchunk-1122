package dev.superchunk.gpu;

import dev.superchunk.gpu.Mc1122OverworldParams.OctaveTables;
import dev.superchunk.worldgen.FastRandom;
import dev.superchunk.gpu.Mc1122OverworldParams.Settings;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

/**
 * Bit-exact fp64 parity verification harness for SuperChunk 1.12.2 OpenCL terrain kernels.
 *
 * <p>Provides two complementary verification modes:
 * <ol>
 *   <li>{@link #verifyOpenCL}: runs {@link GpuTerrainBatcher} on a live OpenCL device (GPU or
 *       OpenCL CPU runtime) and compares every heightmap {@code double} bit-for-bit and every
 *       block {@code char} against {@link Mc1122CpuReference}.</li>
 *   <li>{@link #verifyClSourceViaHostC}: compiles the exact classpath {@code mc1122_noise.cl} and
 *       {@code mc1122_overworld.cl} sources with {@code gcc -O2 -ffp-contract=off} through a
 *       minimal OpenCL-to-C macro shim (zero lines of `.cl` modified) and verifies bit-exact
 *       fp64 parity across millions of blocks even on headless CI/VMs without a GPU ICD.</li>
 * </ol>
 */
public final class Mc1122NoiseParity {

    public static final char TEST_STONE_ID = 16;   // vanilla stone blockstate id (1 << 4)
    public static final char TEST_WATER_ID = 144;  // vanilla water blockstate id (9 << 4)

    private Mc1122NoiseParity() {
    }

    public record ParityReport(
            String mode,
            long worldSeed,
            boolean amplified,
            int chunkCount,
            long totalHeightmapSamples,
            long heightmapBitMismatches,
            double maxHeightmapAbsDiff,
            long totalBlocks,
            long blockMismatches,
            long cpuNanos,
            long kernelNanos
    ) {
        public boolean isBitExact() {
            return heightmapBitMismatches == 0L && blockMismatches == 0L;
        }

        public String summary() {
            return String.format(
                    "[%s] seed=%d amplified=%s chunks=%d | heightmap=%d (bitDiffs=%d, maxAbsDiff=%.3e) | "
                            + "blocks=%d (diffs=%d) | cpu=%.1f ms, kernel=%.1f ms",
                    mode, worldSeed, amplified, chunkCount,
                    totalHeightmapSamples, heightmapBitMismatches, maxHeightmapAbsDiff,
                    totalBlocks, blockMismatches,
                    cpuNanos / 1e6, kernelNanos / 1e6
            );
        }
    }

    /** Deterministic test fixture with diverse vanilla biome heights/variations and chunk coords. */
    public record TestBatch(int[] chunkCoords, float[] biomeBaseHeights, float[] biomeHeightVars) {
    }

    // Representative vanilla 1.12.2 (baseHeight, heightVariation) pairs:
    // Deep Ocean, Ocean, River, Swamp, Plains, Forest, Desert, Extreme Hills, Savanna Plateau, Mesa Plateau
    private static final float[] SAMPLE_BASE_HEIGHTS = {
            -1.8F, -1.0F, -0.5F, -0.2F, 0.125F, 0.1F, 0.125F, 1.0F, 1.5F, 1.5F
    };
    private static final float[] SAMPLE_HEIGHT_VARS = {
            0.1F, 0.1F, 0.0F, 0.1F, 0.05F, 0.2F, 0.05F, 0.5F, 0.025F, 0.025F
    };

    public static TestBatch buildTestBatch(long seed, int chunkCount) {
        // Thread-confined local Random (created, consumed and discarded in this
        // call): FastRandom is bit-identical here, see q-superchunk-port-0221.
        Random r = new FastRandom(seed ^ 0x517CC1B727220A95L);
        int[] coords = new int[chunkCount * 2];
        float[] base = new float[chunkCount * Mc1122OverworldParams.BIOME_GRID_SIZE];
        float[] var = new float[chunkCount * Mc1122OverworldParams.BIOME_GRID_SIZE];

        for (int c = 0; c < chunkCount; c++) {
            int cx;
            int cz;
            if (c < 16) {
                // Origin neighborhood (-2..+1)
                cx = (c % 4) - 2;
                cz = (c / 4) - 2;
            } else if (c < 24) {
                // Large coordinates exercising `% 16777216L` octave wrap
                cx = (c % 2 == 0 ? 1 : -1) * (100_000 + c * 137);
                cz = (c % 3 == 0 ? -1 : 1) * (250_000 + c * 251);
            } else {
                cx = r.nextInt(40_001) - 20_000;
                cz = r.nextInt(40_001) - 20_000;
            }
            coords[c * 2] = cx;
            coords[c * 2 + 1] = cz;

            int bOff = c * Mc1122OverworldParams.BIOME_GRID_SIZE;
            // Mix smooth and sharp biome transitions across the 10x10 grid
            int primary = r.nextInt(SAMPLE_BASE_HEIGHTS.length);
            int secondary = r.nextInt(SAMPLE_BASE_HEIGHTS.length);
            for (int i = 0; i < Mc1122OverworldParams.BIOME_GRID_SIZE; i++) {
                int pick = (r.nextInt(4) == 0) ? r.nextInt(SAMPLE_BASE_HEIGHTS.length)
                        : ((i % 10) < 5 ? primary : secondary);
                base[bOff + i] = SAMPLE_BASE_HEIGHTS[pick];
                var[bOff + i] = SAMPLE_HEIGHT_VARS[pick];
            }
        }
        return new TestBatch(coords, base, var);
    }

    /**
     * Runs live OpenCL parity check against {@link Mc1122CpuReference}. Returns {@code null}
     * if no OpenCL device is available.
     */
    public static ParityReport verifyOpenCL(long worldSeed, int chunkCount, Settings settings) {
        if (!OpenCLBackend.isAvailable()) {
            return null;
        }
        OctaveTables tables = OctaveTables.fromWorldSeed(worldSeed);
        float[] weights = Mc1122OverworldParams.computeBiomeWeights();
        TestBatch batch = buildTestBatch(worldSeed, chunkCount);

        long cpuStart = System.nanoTime();
        double[] refHm = new double[chunkCount * Mc1122OverworldParams.HEIGHTMAP_SIZE];
        char[] refPrimers = new char[chunkCount * Mc1122OverworldParams.PRIMER_SIZE];
        for (int c = 0; c < chunkCount; c++) {
            double[] hm = Mc1122CpuReference.generateHeightmap(
                    tables, settings, weights,
                    batch.chunkCoords()[c * 2], batch.chunkCoords()[c * 2 + 1],
                    batch.biomeBaseHeights(), batch.biomeHeightVars(),
                    c * Mc1122OverworldParams.BIOME_GRID_SIZE);
            System.arraycopy(hm, 0, refHm, c * Mc1122OverworldParams.HEIGHTMAP_SIZE, hm.length);
            Mc1122CpuReference.setBlocksInChunk(
                    hm, settings.seaLevel(), TEST_STONE_ID, TEST_WATER_ID,
                    refPrimers, c * Mc1122OverworldParams.PRIMER_SIZE);
        }
        long cpuNanos = System.nanoTime() - cpuStart;

        try (GpuTerrainBatcher batcher = new GpuTerrainBatcher(tables, settings)) {
            if (!batcher.isGpuReady()) {
                return null;
            }
            GpuTerrainBatcher.BatchResult res = batcher.generateBatch(
                    batch.chunkCoords(), batch.biomeBaseHeights(), batch.biomeHeightVars(),
                    TEST_STONE_ID, TEST_WATER_ID);
            if (!res.usedGpu()) {
                return null;
            }
            String mode = "OpenCL-" + (res.fp32() ? "fp32" : "fp64") + "(" + OpenCLBackend.getDevice().name() + ")";
            return compareOutputs(mode, worldSeed, settings.amplified(), chunkCount,
                    refHm, refPrimers, res.heightMaps(), res.primers(), cpuNanos, res.elapsedNanos());
        }
    }

    /**
     * Compiles the exact classpath OpenCL C kernel sources ({@code mc1122_noise.cl} +
     * {@code mc1122_overworld.cl}) with {@code gcc -O2 -ffp-contract=off} and executes them
     * against {@link Mc1122CpuReference} in fp64 mode.
     */
    public static ParityReport verifyClSourceViaHostC(long worldSeed, int chunkCount, Settings settings)
            throws IOException, InterruptedException {
        OctaveTables tables = OctaveTables.fromWorldSeed(worldSeed);
        float[] weights = Mc1122OverworldParams.computeBiomeWeights();
        TestBatch batch = buildTestBatch(worldSeed, chunkCount);

        long cpuStart = System.nanoTime();
        double[] refHm = new double[chunkCount * Mc1122OverworldParams.HEIGHTMAP_SIZE];
        char[] refPrimers = new char[chunkCount * Mc1122OverworldParams.PRIMER_SIZE];
        for (int c = 0; c < chunkCount; c++) {
            double[] hm = Mc1122CpuReference.generateHeightmap(
                    tables, settings, weights,
                    batch.chunkCoords()[c * 2], batch.chunkCoords()[c * 2 + 1],
                    batch.biomeBaseHeights(), batch.biomeHeightVars(),
                    c * Mc1122OverworldParams.BIOME_GRID_SIZE);
            System.arraycopy(hm, 0, refHm, c * Mc1122OverworldParams.HEIGHTMAP_SIZE, hm.length);
            Mc1122CpuReference.setBlocksInChunk(
                    hm, settings.seaLevel(), TEST_STONE_ID, TEST_WATER_ID,
                    refPrimers, c * Mc1122OverworldParams.PRIMER_SIZE);
        }
        long cpuNanos = System.nanoTime() - cpuStart;

        Path tmpDir = Files.createTempDirectory("sc1122-cl-parity");
        try {
            Path clFile = tmpDir.resolve("kernels.cl");
            Path harnessC = tmpDir.resolve("harness.c");
            Path exe = tmpDir.resolve("harness");
            Path inFile = tmpDir.resolve("input.bin");
            Path outFile = tmpDir.resolve("output.bin");

            Files.writeString(clFile, Mc1122KernelSource.loadOverworldProgramSource());
            Files.writeString(harnessC, HOST_C_HARNESS_SOURCE);

            Process compile = new ProcessBuilder(
                    "gcc", "-O2", "-ffp-contract=off", "-std=c11",
                    "-I", tmpDir.toString(),
                    harnessC.toString(), "-o", exe.toString(), "-lm"
            ).redirectErrorStream(true).start();
            String compileOut = new String(compile.getInputStream().readAllBytes());
            int compileRc = compile.waitFor();
            if (compileRc != 0) {
                throw new IllegalStateException("gcc failed compiling OpenCL kernels (rc=" + compileRc + "):\n" + compileOut);
            }

            writeHostInput(inFile, chunkCount, batch, weights, tables, settings);

            long kStart = System.nanoTime();
            Process run = new ProcessBuilder(exe.toString(), inFile.toString(), outFile.toString())
                    .redirectErrorStream(true).start();
            String runOut = new String(run.getInputStream().readAllBytes());
            int runRc = run.waitFor();
            long kernelNanos = System.nanoTime() - kStart;
            if (runRc != 0) {
                throw new IllegalStateException("C kernel harness failed (rc=" + runRc + "):\n" + runOut);
            }

            int totalHm = chunkCount * Mc1122OverworldParams.HEIGHTMAP_SIZE;
            int totalBlocks = chunkCount * Mc1122OverworldParams.PRIMER_SIZE;
            double[] clHm = new double[totalHm];
            char[] clPrimers = new char[totalBlocks];
            readHostOutput(outFile, clHm, clPrimers);

            return compareOutputs("HostC-fp64(exact-.cl)", worldSeed, settings.amplified(), chunkCount,
                    refHm, refPrimers, clHm, clPrimers, cpuNanos, kernelNanos);
        } finally {
            try (var stream = Files.list(tmpDir)) {
                stream.forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (IOException ignored) {
                    }
                });
            }
            Files.deleteIfExists(tmpDir);
        }
    }

    private static ParityReport compareOutputs(
            String mode, long worldSeed, boolean amplified, int chunkCount,
            double[] refHm, char[] refPrimers,
            double[] actHm, char[] actPrimers,
            long cpuNanos, long kernelNanos) {
        long hmBitDiffs = 0L;
        double maxAbsDiff = 0.0;
        for (int i = 0; i < refHm.length; i++) {
            if (Double.doubleToRawLongBits(refHm[i]) != Double.doubleToRawLongBits(actHm[i])) {
                hmBitDiffs++;
                double d = Math.abs(refHm[i] - actHm[i]);
                if (d > maxAbsDiff) {
                    maxAbsDiff = d;
                }
            }
        }

        long blockDiffs = 0L;
        for (int i = 0; i < refPrimers.length; i++) {
            if (refPrimers[i] != actPrimers[i]) {
                blockDiffs++;
            }
        }

        return new ParityReport(
                mode, worldSeed, amplified, chunkCount,
                refHm.length, hmBitDiffs, maxAbsDiff,
                refPrimers.length, blockDiffs,
                cpuNanos, kernelNanos
        );
    }

    private static void writeHostInput(
            Path path, int chunkCount, TestBatch batch, float[] weights,
            OctaveTables tables, Settings s) throws IOException {
        try (DataOutputStream dos = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(path)))) {
            ByteBuffer le = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
            writeIntLE(dos, le, chunkCount);
            writeIntLE(dos, le, s.seaLevel());
            writeIntLE(dos, le, s.amplified() ? 1 : 0);
            writeIntLE(dos, le, TEST_STONE_ID);
            writeIntLE(dos, le, TEST_WATER_ID);
            writeFloatLE(dos, le, s.coordinateScale());
            writeFloatLE(dos, le, s.heightScale());
            writeFloatLE(dos, le, s.upperLimitScale());
            writeFloatLE(dos, le, s.lowerLimitScale());
            writeFloatLE(dos, le, s.depthNoiseScaleX());
            writeFloatLE(dos, le, s.depthNoiseScaleZ());
            writeFloatLE(dos, le, s.mainNoiseScaleX());
            writeFloatLE(dos, le, s.mainNoiseScaleY());
            writeFloatLE(dos, le, s.mainNoiseScaleZ());
            writeFloatLE(dos, le, s.baseSize());
            writeFloatLE(dos, le, s.stretchY());
            writeFloatLE(dos, le, s.biomeDepthWeight());
            writeFloatLE(dos, le, s.biomeDepthOffset());
            writeFloatLE(dos, le, s.biomeScaleWeight());
            writeFloatLE(dos, le, s.biomeScaleOffset());

            for (float w : weights) writeFloatLE(dos, le, w);
            dos.write(tables.perms());
            for (double c : tables.coords()) writeDoubleLE(dos, le, c);
            for (int cc : batch.chunkCoords()) writeIntLE(dos, le, cc);
            for (float b : batch.biomeBaseHeights()) writeFloatLE(dos, le, b);
            for (float v : batch.biomeHeightVars()) writeFloatLE(dos, le, v);
        }
    }

    private static void readHostOutput(Path path, double[] hmOut, char[] primersOut) throws IOException {
        byte[] all = Files.readAllBytes(path);
        ByteBuffer buf = ByteBuffer.wrap(all).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < hmOut.length; i++) {
            hmOut[i] = buf.getDouble();
        }
        for (int i = 0; i < primersOut.length; i++) {
            primersOut[i] = (char) (buf.getShort() & 0xFFFF);
        }
    }

    private static void writeIntLE(DataOutputStream dos, ByteBuffer le, int v) throws IOException {
        le.clear();
        le.putInt(v);
        dos.write(le.array(), 0, 4);
    }

    private static void writeFloatLE(DataOutputStream dos, ByteBuffer le, float v) throws IOException {
        le.clear();
        le.putFloat(v);
        dos.write(le.array(), 0, 4);
    }

    private static void writeDoubleLE(DataOutputStream dos, ByteBuffer le, double v) throws IOException {
        le.clear();
        le.putDouble(v);
        dos.write(le.array(), 0, 8);
    }

    private static final String HOST_C_HARNESS_SOURCE = """
            #include <stdint.h>
            #include <stdio.h>
            #include <stdlib.h>

            #define SC_HOST_C_SHIM 1
            typedef double real;
            #define REAL_C(x) ((double)(x))
            typedef uint8_t uchar;
            typedef uint16_t ushort;
            #define __global
            #define __constant static const
            #define __kernel static

            static size_t sc_gid_0 = 0;
            static inline size_t get_global_id(unsigned int dim) {
                (void)dim;
                return sc_gid_0;
            }

            #define inline static inline
            #include "kernels.cl"

            int main(int argc, char** argv) {
                if (argc != 3) return 2;
                FILE* in = fopen(argv[1], "rb");
                if (!in) return 3;

                int numChunks, seaLevel, isAmplified, stoneId, oceanId;
                float coordinateScale, heightScale, upperLimitScale, lowerLimitScale;
                float depthNoiseScaleX, depthNoiseScaleZ;
                float mainNoiseScaleX, mainNoiseScaleY, mainNoiseScaleZ;
                float baseSize, stretchY;
                float biomeDepthWeight, biomeDepthOffset, biomeScaleWeight, biomeScaleOffset;

                if (fread(&numChunks, 4, 1, in) != 1) return 4;
                if (fread(&seaLevel, 4, 1, in) != 1) return 4;
                if (fread(&isAmplified, 4, 1, in) != 1) return 4;
                if (fread(&stoneId, 4, 1, in) != 1) return 4;
                if (fread(&oceanId, 4, 1, in) != 1) return 4;
                if (fread(&coordinateScale, 4, 1, in) != 1) return 4;
                if (fread(&heightScale, 4, 1, in) != 1) return 4;
                if (fread(&upperLimitScale, 4, 1, in) != 1) return 4;
                if (fread(&lowerLimitScale, 4, 1, in) != 1) return 4;
                if (fread(&depthNoiseScaleX, 4, 1, in) != 1) return 4;
                if (fread(&depthNoiseScaleZ, 4, 1, in) != 1) return 4;
                if (fread(&mainNoiseScaleX, 4, 1, in) != 1) return 4;
                if (fread(&mainNoiseScaleY, 4, 1, in) != 1) return 4;
                if (fread(&mainNoiseScaleZ, 4, 1, in) != 1) return 4;
                if (fread(&baseSize, 4, 1, in) != 1) return 4;
                if (fread(&stretchY, 4, 1, in) != 1) return 4;
                if (fread(&biomeDepthWeight, 4, 1, in) != 1) return 4;
                if (fread(&biomeDepthOffset, 4, 1, in) != 1) return 4;
                if (fread(&biomeScaleWeight, 4, 1, in) != 1) return 4;
                if (fread(&biomeScaleOffset, 4, 1, in) != 1) return 4;

                float biomeWeights[25];
                uchar perms[56 * 256];
                double coords[56 * 3];
                if (fread(biomeWeights, 4, 25, in) != 25) return 5;
                if (fread(perms, 1, 56 * 256, in) != 56 * 256) return 5;
                if (fread(coords, 8, 56 * 3, in) != 56 * 3) return 5;

                int* chunkCoords = (int*)malloc((size_t)numChunks * 2 * sizeof(int));
                float* biomeBase = (float*)malloc((size_t)numChunks * 100 * sizeof(float));
                float* biomeVar  = (float*)malloc((size_t)numChunks * 100 * sizeof(float));
                double* hm       = (double*)malloc((size_t)numChunks * 825 * sizeof(double));
                ushort* primers  = (ushort*)malloc((size_t)numChunks * 65536 * sizeof(ushort));
                if (!chunkCoords || !biomeBase || !biomeVar || !hm || !primers) return 6;

                if (fread(chunkCoords, 4, (size_t)numChunks * 2, in) != (size_t)numChunks * 2) return 7;
                if (fread(biomeBase, 4, (size_t)numChunks * 100, in) != (size_t)numChunks * 100) return 7;
                if (fread(biomeVar, 4, (size_t)numChunks * 100, in) != (size_t)numChunks * 100) return 7;
                fclose(in);

                for (size_t g = 0; g < (size_t)numChunks * 25; g++) {
                    sc_gid_0 = g;
                    mc1122_overworld_heightmap(
                        numChunks, chunkCoords, biomeBase, biomeVar, biomeWeights,
                        perms, coords,
                        coordinateScale, heightScale, upperLimitScale, lowerLimitScale,
                        depthNoiseScaleX, depthNoiseScaleZ,
                        mainNoiseScaleX, mainNoiseScaleY, mainNoiseScaleZ,
                        baseSize, stretchY,
                        biomeDepthWeight, biomeDepthOffset, biomeScaleWeight, biomeScaleOffset,
                        isAmplified, hm);
                }

                for (size_t g = 0; g < (size_t)numChunks * 512; g++) {
                    sc_gid_0 = g;
                    mc1122_overworld_blocks(
                        numChunks, hm, seaLevel, (ushort)stoneId, (ushort)oceanId, primers);
                }

                FILE* out = fopen(argv[2], "wb");
                if (!out) return 8;
                fwrite(hm, sizeof(double), (size_t)numChunks * 825, out);
                fwrite(primers, sizeof(ushort), (size_t)numChunks * 65536, out);
                fclose(out);

                free(chunkCoords);
                free(biomeBase);
                free(biomeVar);
                free(hm);
                free(primers);
                return 0;
            }
            """;
}
