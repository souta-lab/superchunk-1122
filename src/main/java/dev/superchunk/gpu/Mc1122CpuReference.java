package dev.superchunk.gpu;

import dev.superchunk.gpu.Mc1122OverworldParams.OctaveTables;
import dev.superchunk.gpu.Mc1122OverworldParams.Settings;

import java.util.Arrays;

/**
 * Pure-Java bit-exact reference implementation of Minecraft 1.12.2
 * {@code NoiseGeneratorImproved}, {@code NoiseGeneratorOctaves}, and
 * {@code ChunkGeneratorOverworld} ({@code generateHeightmap} + {@code setBlocksInChunk}).
 *
 * <p>Serves two roles:
 * <ol>
 *   <li>Golden oracle for fp64 bit-exact GPU parity verification ({@link Mc1122NoiseParity}).</li>
 *   <li>Zero-dependency CPU fallback inside {@link GpuTerrainBatcher} when the Vulkan GPU path is unavailable.</li>
 * </ol>
 */
public final class Mc1122CpuReference {

    private static final double CELL_EPS = 1.0e-3;
    private static final int ALL_Z5_MASK = 0x1F;

    private static final class Scratch {
        final double[] depthRegion = new double[25];
        final double[] mainRegion = new double[Mc1122OverworldParams.HEIGHTMAP_SIZE];
        final double[] minRegion = new double[Mc1122OverworldParams.HEIGHTMAP_SIZE];
        final double[] maxRegion = new double[Mc1122OverworldParams.HEIGHTMAP_SIZE];

        final long[] minColMasks = new long[25];
        final long[] maxColMasks = new long[25];
        final long[] minXMasks = new long[5];
        final long[] maxXMasks = new long[5];
        final int[] minZMasks = new int[5 * 33];
        final int[] maxZMasks = new int[5 * 33];

        int[] l4Arr = new int[33];
        int[] runIdArr = new int[33];
        double[] d9FirstArr = new double[33];
        double[] d9m1FirstArr = new double[33];
        double[] d10Arr = new double[33];

        int[] i4Arr = new int[5];
        double[] d7Arr = new double[5];
        double[] d7m1Arr = new double[5];
        double[] d8Arr = new double[5];

        double[] v1Arr = new double[5];
        double[] v2Arr = new double[5];
        double[] v3Arr = new double[5];
        double[] v4Arr = new double[5];

        void ensureY(int ySize) {
            if (l4Arr.length < ySize) {
                l4Arr = new int[ySize];
                runIdArr = new int[ySize];
                d9FirstArr = new double[ySize];
                d9m1FirstArr = new double[ySize];
                d10Arr = new double[ySize];
            }
        }

        void ensureZ(int zSize) {
            if (i4Arr.length < zSize) {
                i4Arr = new int[zSize];
                d7Arr = new double[zSize];
                d7m1Arr = new double[zSize];
                d8Arr = new double[zSize];
                v1Arr = new double[zSize];
                v2Arr = new double[zSize];
                v3Arr = new double[zSize];
                v4Arr = new double[zSize];
            }
        }
    }

    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    private Mc1122CpuReference() {
    }

    private static long lfloor(double v) {
        long i = (long) v;
        return v < (double) i ? i - 1L : i;
    }

    private static double lerp(double t, double a, double b) {
        return a + t * (b - a);
    }

    private static double wrapCoord(double v) {
        long k = lfloor(v);
        v -= k;
        k %= 16777216L;
        return v + k;
    }

    /** Exact vanilla 1.12.2 {@code NoiseGeneratorOctaves.generateNoiseOctaves} (ySize == 1). */
    public static double[] generateOctaves2D(
            OctaveTables tables, int octaveOffset, int octaves,
            int xOffset, int zOffset, int xSize, int zSize,
            double xScale, double zScale) {
        double[] out = new double[xSize * zSize];
        Scratch sc = SCRATCH.get();
        sc.ensureZ(zSize);
        accumulateOctaves2D(out, tables, octaveOffset, octaves, xOffset, zOffset, xSize, zSize, xScale, zScale, sc);
        return out;
    }

    private static void accumulateOctaves2D(
            double[] out, OctaveTables tables, int octaveOffset, int octaves,
            int xOffset, int zOffset, int xSize, int zSize,
            double xScale, double zScale, Scratch sc) {
        double[] coords = tables.coords();
        double d3 = 1.0;
        for (int j = 0; j < octaves; j++) {
            int slot = octaveOffset + j;
            accumulateOctave2D(out,
                    tables.perms512[slot], tables.gradX512[slot], tables.gradY512[slot], tables.gradZ512[slot],
                    coords[slot * 3], coords[slot * 3 + 2],
                    wrapCoord(xOffset * d3 * xScale), wrapCoord(zOffset * d3 * zScale),
                    xSize, zSize, xScale * d3, zScale * d3, 1.0 / d3, sc);
            d3 /= 2.0;
        }
    }

    private static void accumulateOctave2D(
            double[] out, int[] p, double[] gx, double[] gy, double[] gz,
            double xo, double zo, double d0, double d2,
            int xSize, int zSize, double xScaleOct, double zScaleOct, double d16, Scratch sc) {
        int[] l6Arr = sc.i4Arr;
        double[] d19Arr = sc.d7Arr;
        double[] d19m1Arr = sc.d7m1Arr;
        double[] d20Arr = sc.d8Arr;

        precomputeZ(d2, zScaleOct, zo, zSize, l6Arr, d19Arr, d19m1Arr, d20Arr);

        int idx = 0;
        for (int j2 = 0; j2 < xSize; j2++) {
            double d17 = d0 + j2 * xScaleOct + xo;
            int i6 = (int) d17;
            if (d17 < i6) {
                i6--;
            }
            int k2 = i6 & 0xFF;
            d17 -= i6;
            double d18 = d17 * d17 * d17 * (d17 * (d17 * 6.0 - 15.0) + 10.0);
            double d17m1 = d17 - 1.0;

            int pi5 = p[p[k2]];
            int pj_ = p[p[k2 + 1]];

            for (int j6 = 0; j6 < zSize; j6++) {
                int l6 = l6Arr[j6];
                double d19 = d19Arr[j6];
                double d19m1 = d19m1Arr[j6];
                double d20 = d20Arr[j6];

                int j5 = pi5 + l6;
                int k5 = pj_ + l6;

                double g00 = gx[j5] * d17 + gz[j5] * d19;
                double g10 = gx[k5] * d17m1 + gy[k5] * 0.0 + gz[k5] * d19;
                double g01 = gx[j5 + 1] * d17 + gy[j5 + 1] * 0.0 + gz[j5 + 1] * d19m1;
                double g11 = gx[k5 + 1] * d17m1 + gy[k5 + 1] * 0.0 + gz[k5 + 1] * d19m1;

                double d14 = lerp(d18, g00, g10);
                double d15 = lerp(d18, g01, g11);
                out[idx++] += lerp(d20, d14, d15) * d16;
            }
        }
    }

    private static boolean precomputeY(
            double d1, double yScaleOct, double yo, int ySize,
            int[] l4Arr, int[] runIdArr, double[] d9FirstArr, double[] d9m1FirstArr, double[] d10Arr) {
        boolean allYChanged = true;
        int prevL = -1;
        int run = 0;
        double firstD9 = 0.0;
        double firstD9m1 = 0.0;
        for (int j4 = 0; j4 < ySize; j4++) {
            double d9 = d1 + j4 * yScaleOct + yo;
            int k4 = (int) d9;
            if (d9 < k4) {
                k4--;
            }
            int l4 = k4 & 0xFF;
            d9 -= k4;
            if (j4 == 0 || l4 != prevL) {
                run++;
                firstD9 = d9;
                firstD9m1 = d9 - 1.0;
                prevL = l4;
            } else {
                allYChanged = false;
            }
            l4Arr[j4] = l4;
            runIdArr[j4] = run;
            d9FirstArr[j4] = firstD9;
            d9m1FirstArr[j4] = firstD9m1;
            d10Arr[j4] = d9 * d9 * d9 * (d9 * (d9 * 6.0 - 15.0) + 10.0);
        }
        return allYChanged;
    }

    private static void precomputeZ(
            double d2, double zScaleOct, double zo, int zSize,
            int[] i4Arr, double[] d7Arr, double[] d7m1Arr, double[] d8Arr) {
        for (int k3 = 0; k3 < zSize; k3++) {
            double d7 = d2 + k3 * zScaleOct + zo;
            int l3 = (int) d7;
            if (d7 < l3) {
                l3--;
            }
            i4Arr[k3] = l3 & 0xFF;
            d7 -= l3;
            d7Arr[k3] = d7;
            d7m1Arr[k3] = d7 - 1.0;
            d8Arr[k3] = d7 * d7 * d7 * (d7 * (d7 * 6.0 - 15.0) + 10.0);
        }
    }

    /** Exact vanilla 1.12.2 {@code NoiseGeneratorOctaves.generateNoiseOctaves} (ySize > 1). */
    public static double[] generateOctaves3D(
            OctaveTables tables, int octaveOffset, int octaves,
            int xOffset, int yOffset, int zOffset, int xSize, int ySize, int zSize,
            double xScale, double yScale, double zScale) {
        double[] out = new double[xSize * ySize * zSize];
        Scratch sc = SCRATCH.get();
        sc.ensureY(ySize);
        sc.ensureZ(zSize);
        accumulateOctaves3D(out, tables, octaveOffset, octaves,
                xOffset, yOffset, zOffset, xSize, ySize, zSize, xScale, yScale, zScale, sc);
        return out;
    }

    private static void accumulateOctaves3D(
            double[] out, OctaveTables tables, int octaveOffset, int octaves,
            int xOffset, int yOffset, int zOffset, int xSize, int ySize, int zSize,
            double xScale, double yScale, double zScale, Scratch sc) {
        double[] coords = tables.coords();
        double d3 = 1.0;
        for (int j = 0; j < octaves; j++) {
            int slot = octaveOffset + j;
            double xo = coords[slot * 3];
            double yo = coords[slot * 3 + 1];
            double zo = coords[slot * 3 + 2];

            double d0 = wrapCoord(xOffset * d3 * xScale);
            double d1 = yOffset * d3 * yScale;
            double d2 = wrapCoord(zOffset * d3 * zScale);
            double xScaleOct = xScale * d3;
            double yScaleOct = yScale * d3;
            double zScaleOct = zScale * d3;
            double invScale = 1.0 / d3;

            boolean allYChanged = precomputeY(d1, yScaleOct, yo, ySize,
                    sc.l4Arr, sc.runIdArr, sc.d9FirstArr, sc.d9m1FirstArr, sc.d10Arr);
            precomputeZ(d2, zScaleOct, zo, zSize, sc.i4Arr, sc.d7Arr, sc.d7m1Arr, sc.d8Arr);

            if (allYChanged) {
                accumulateOctave3DAllY(out,
                        tables.perms512[slot], tables.gradX512[slot], tables.gradY512[slot], tables.gradZ512[slot],
                        xo, d0, xScaleOct, invScale, xSize, ySize, zSize, sc);
            } else {
                accumulateOctave3DCached(out,
                        tables.perms512[slot], tables.gradX512[slot], tables.gradY512[slot], tables.gradZ512[slot],
                        xo, d0, xScaleOct, invScale, xSize, ySize, zSize, sc);
            }
            d3 /= 2.0;
        }
    }

    private static void accumulateOctave3DAllY(
            double[] out, int[] p, double[] gx, double[] gy, double[] gz,
            double xo, double d0, double xScaleOct, double invScale,
            int xSize, int ySize, int zSize, Scratch sc) {
        int[] l4Arr = sc.l4Arr;
        double[] d9Arr = sc.d9FirstArr;
        double[] d9m1Arr = sc.d9m1FirstArr;
        double[] d10Arr = sc.d10Arr;
        int[] i4Arr = sc.i4Arr;
        double[] d7Arr = sc.d7Arr;
        double[] d7m1Arr = sc.d7m1Arr;
        double[] d8Arr = sc.d8Arr;
        int xzStride = zSize * ySize;

        for (int l2 = 0; l2 < xSize; l2++) {
            double d5 = d0 + l2 * xScaleOct + xo;
            int i3 = (int) d5;
            if (d5 < i3) {
                i3--;
            }
            int j3 = i3 & 0xFF;
            d5 -= i3;
            double d6 = d5 * d5 * d5 * (d5 * (d5 * 6.0 - 15.0) + 10.0);
            double d5m1 = d5 - 1.0;
            int permX0 = p[j3];
            int permX1 = p[j3 + 1];
            int xBase = l2 * xzStride;

            for (int j4 = 0; j4 < ySize; j4++) {
                int l4 = l4Arr[j4];
                double d9 = d9Arr[j4];
                double d9m1 = d9m1Arr[j4];
                double d10 = d10Arr[j4];

                int ll = permX0 + l4;
                int p_ll = p[ll];
                int p_ll1 = p[ll + 1];
                int k1 = permX1 + l4;
                int p_k1 = p[k1];
                int p_k11 = p[k1 + 1];

                int outIdx = xBase + j4;
                for (int k3 = 0; k3 < zSize; k3++) {
                    int i4 = i4Arr[k3];
                    double d7 = d7Arr[k3];
                    double d7m1 = d7m1Arr[k3];
                    int i1 = p_ll + i4;
                    int j1 = p_ll1 + i4;
                    int l1 = p_k1 + i4;
                    int i2 = p_k11 + i4;

                    double v1 = lerp(d6,
                            gx[i1] * d5 + gy[i1] * d9 + gz[i1] * d7,
                            gx[l1] * d5m1 + gy[l1] * d9 + gz[l1] * d7);
                    double v2 = lerp(d6,
                            gx[j1] * d5 + gy[j1] * d9m1 + gz[j1] * d7,
                            gx[i2] * d5m1 + gy[i2] * d9m1 + gz[i2] * d7);
                    double v3 = lerp(d6,
                            gx[i1 + 1] * d5 + gy[i1 + 1] * d9 + gz[i1 + 1] * d7m1,
                            gx[l1 + 1] * d5m1 + gy[l1 + 1] * d9 + gz[l1 + 1] * d7m1);
                    double v4 = lerp(d6,
                            gx[j1 + 1] * d5 + gy[j1 + 1] * d9m1 + gz[j1 + 1] * d7m1,
                            gx[i2 + 1] * d5m1 + gy[i2 + 1] * d9m1 + gz[i2 + 1] * d7m1);

                    double d11 = lerp(d10, v1, v2);
                    double d12 = lerp(d10, v3, v4);
                    out[outIdx] += lerp(d8Arr[k3], d11, d12) * invScale;
                    outIdx += ySize;
                }
            }
        }
    }

    private static void accumulateOctave3DCached(
            double[] out, int[] p, double[] gx, double[] gy, double[] gz,
            double xo, double d0, double xScaleOct, double invScale,
            int xSize, int ySize, int zSize, Scratch sc) {
        int[] l4Arr = sc.l4Arr;
        double[] d9Arr = sc.d9FirstArr;
        double[] d9m1Arr = sc.d9m1FirstArr;
        double[] d10Arr = sc.d10Arr;
        int[] i4Arr = sc.i4Arr;
        double[] d7Arr = sc.d7Arr;
        double[] d7m1Arr = sc.d7m1Arr;
        double[] d8Arr = sc.d8Arr;
        double[] v1Arr = sc.v1Arr;
        double[] v2Arr = sc.v2Arr;
        double[] v3Arr = sc.v3Arr;
        double[] v4Arr = sc.v4Arr;
        int xzStride = zSize * ySize;

        for (int l2 = 0; l2 < xSize; l2++) {
            double d5 = d0 + l2 * xScaleOct + xo;
            int i3 = (int) d5;
            if (d5 < i3) {
                i3--;
            }
            int j3 = i3 & 0xFF;
            d5 -= i3;
            double d6 = d5 * d5 * d5 * (d5 * (d5 * 6.0 - 15.0) + 10.0);
            double d5m1 = d5 - 1.0;
            int permX0 = p[j3];
            int permX1 = p[j3 + 1];
            int xBase = l2 * xzStride;

            int prevL4 = -1;
            for (int j4 = 0; j4 < ySize; j4++) {
                int l4 = l4Arr[j4];
                double d10 = d10Arr[j4];
                int outIdx = xBase + j4;

                if (j4 == 0 || l4 != prevL4) {
                    prevL4 = l4;
                    double d9 = d9Arr[j4];
                    double d9m1 = d9m1Arr[j4];
                    int ll = permX0 + l4;
                    int p_ll = p[ll];
                    int p_ll1 = p[ll + 1];
                    int k1 = permX1 + l4;
                    int p_k1 = p[k1];
                    int p_k11 = p[k1 + 1];

                    for (int k3 = 0; k3 < zSize; k3++) {
                        int i4 = i4Arr[k3];
                        double d7 = d7Arr[k3];
                        double d7m1 = d7m1Arr[k3];
                        int i1 = p_ll + i4;
                        int j1 = p_ll1 + i4;
                        int l1 = p_k1 + i4;
                        int i2 = p_k11 + i4;

                        double v1 = lerp(d6,
                                gx[i1] * d5 + gy[i1] * d9 + gz[i1] * d7,
                                gx[l1] * d5m1 + gy[l1] * d9 + gz[l1] * d7);
                        double v2 = lerp(d6,
                                gx[j1] * d5 + gy[j1] * d9m1 + gz[j1] * d7,
                                gx[i2] * d5m1 + gy[i2] * d9m1 + gz[i2] * d7);
                        double v3 = lerp(d6,
                                gx[i1 + 1] * d5 + gy[i1 + 1] * d9 + gz[i1 + 1] * d7m1,
                                gx[l1 + 1] * d5m1 + gy[l1 + 1] * d9 + gz[l1 + 1] * d7m1);
                        double v4 = lerp(d6,
                                gx[j1 + 1] * d5 + gy[j1 + 1] * d9m1 + gz[j1 + 1] * d7m1,
                                gx[i2 + 1] * d5m1 + gy[i2 + 1] * d9m1 + gz[i2 + 1] * d7m1);
                        v1Arr[k3] = v1;
                        v2Arr[k3] = v2;
                        v3Arr[k3] = v3;
                        v4Arr[k3] = v4;

                        double d11 = lerp(d10, v1, v2);
                        double d12 = lerp(d10, v3, v4);
                        out[outIdx] += lerp(d8Arr[k3], d11, d12) * invScale;
                        outIdx += ySize;
                    }
                } else {
                    for (int k3 = 0; k3 < zSize; k3++) {
                        double d11 = lerp(d10, v1Arr[k3], v2Arr[k3]);
                        double d12 = lerp(d10, v3Arr[k3], v4Arr[k3]);
                        out[outIdx] += lerp(d8Arr[k3], d11, d12) * invScale;
                        outIdx += ySize;
                    }
                }
            }
        }
    }

    /**
     * Masked 5x33x5 3D octave accumulation (yOffset == 0): only evaluates points whose bit is set
     * in {@code colMasks[l2 * 5 + k3]}. Preserves vanilla's exact y-run gradient cache semantics
     * via {@code d9FirstArr} and {@code runIdArr}.
     */
    private static void accumulateOctaves3DMasked5x33x5(
            double[] out, OctaveTables tables, int octaveOffset, int octaves,
            int xOffset, int zOffset, double xScale, double yScale, double zScale,
            long[] colMasks, long[] xMasks, int[] zMasks, Scratch sc) {
        double[] coords = tables.coords();
        double d3 = 1.0;

        for (int j = 0; j < octaves; j++) {
            int slot = octaveOffset + j;
            double xo = coords[slot * 3];
            double yo = coords[slot * 3 + 1];
            double zo = coords[slot * 3 + 2];

            double d0 = wrapCoord(xOffset * d3 * xScale);
            double d2 = wrapCoord(zOffset * d3 * zScale);
            double xScaleOct = xScale * d3;
            double yScaleOct = yScale * d3;
            double zScaleOct = zScale * d3;
            double invScale = 1.0 / d3;

            boolean allYChanged = precomputeY(0.0, yScaleOct, yo, 33,
                    sc.l4Arr, sc.runIdArr, sc.d9FirstArr, sc.d9m1FirstArr, sc.d10Arr);
            precomputeZ(d2, zScaleOct, zo, 5, sc.i4Arr, sc.d7Arr, sc.d7m1Arr, sc.d8Arr);

            if (allYChanged) {
                accumulateOctave3DMaskedAllY(out,
                        tables.perms512[slot], tables.gradX512[slot], tables.gradY512[slot], tables.gradZ512[slot],
                        xo, d0, xScaleOct, invScale, xMasks, zMasks, sc);
            } else {
                accumulateOctave3DMaskedCached(out,
                        tables.perms512[slot], tables.gradX512[slot], tables.gradY512[slot], tables.gradZ512[slot],
                        xo, d0, xScaleOct, invScale, colMasks, xMasks, sc);
            }
            d3 /= 2.0;
        }
    }

    private static void accumulateOctave3DMaskedAllY(
            double[] out, int[] p, double[] gx, double[] gy, double[] gz,
            double xo, double d0, double xScaleOct, double invScale,
            long[] xMasks, int[] zMasks, Scratch sc) {
        int[] l4Arr = sc.l4Arr;
        double[] d9Arr = sc.d9FirstArr;
        double[] d9m1Arr = sc.d9m1FirstArr;
        double[] d10Arr = sc.d10Arr;
        int[] i4Arr = sc.i4Arr;
        double[] d7Arr = sc.d7Arr;
        double[] d7m1Arr = sc.d7m1Arr;
        double[] d8Arr = sc.d8Arr;

        for (int l2 = 0; l2 < 5; l2++) {
            long xm = xMasks[l2];
            if (xm == 0L) {
                continue;
            }
            double d5 = d0 + l2 * xScaleOct + xo;
            int i3 = (int) d5;
            if (d5 < i3) {
                i3--;
            }
            int j3 = i3 & 0xFF;
            d5 -= i3;
            double d6 = d5 * d5 * d5 * (d5 * (d5 * 6.0 - 15.0) + 10.0);
            double d5m1 = d5 - 1.0;
            int permX0 = p[j3];
            int permX1 = p[j3 + 1];
            int xBase = l2 * 165;
            int zMaskBase = l2 * 33;

            while (xm != 0L) {
                int j4 = Long.numberOfTrailingZeros(xm);
                xm &= xm - 1L;

                int l4 = l4Arr[j4];
                double d9 = d9Arr[j4];
                double d9m1 = d9m1Arr[j4];
                double d10 = d10Arr[j4];

                int ll = permX0 + l4;
                int p_ll = p[ll];
                int p_ll1 = p[ll + 1];
                int k1 = permX1 + l4;
                int p_k1 = p[k1];
                int p_k11 = p[k1 + 1];

                int zm = zMasks[zMaskBase + j4];
                if (zm == ALL_Z5_MASK) {
                    int outIdx = xBase + j4;
                    for (int k3 = 0; k3 < 5; k3++) {
                        int i4 = i4Arr[k3];
                        double d7 = d7Arr[k3];
                        double d7m1 = d7m1Arr[k3];
                        int i1 = p_ll + i4;
                        int j1 = p_ll1 + i4;
                        int l1 = p_k1 + i4;
                        int i2 = p_k11 + i4;

                        double v1 = lerp(d6,
                                gx[i1] * d5 + gy[i1] * d9 + gz[i1] * d7,
                                gx[l1] * d5m1 + gy[l1] * d9 + gz[l1] * d7);
                        double v2 = lerp(d6,
                                gx[j1] * d5 + gy[j1] * d9m1 + gz[j1] * d7,
                                gx[i2] * d5m1 + gy[i2] * d9m1 + gz[i2] * d7);
                        double v3 = lerp(d6,
                                gx[i1 + 1] * d5 + gy[i1 + 1] * d9 + gz[i1 + 1] * d7m1,
                                gx[l1 + 1] * d5m1 + gy[l1 + 1] * d9 + gz[l1 + 1] * d7m1);
                        double v4 = lerp(d6,
                                gx[j1 + 1] * d5 + gy[j1 + 1] * d9m1 + gz[j1 + 1] * d7m1,
                                gx[i2 + 1] * d5m1 + gy[i2 + 1] * d9m1 + gz[i2 + 1] * d7m1);

                        double d11 = lerp(d10, v1, v2);
                        double d12 = lerp(d10, v3, v4);
                        out[outIdx] += lerp(d8Arr[k3], d11, d12) * invScale;
                        outIdx += 33;
                    }
                } else {
                    while (zm != 0) {
                        int k3 = Integer.numberOfTrailingZeros(zm);
                        zm &= zm - 1;

                        int i4 = i4Arr[k3];
                        double d7 = d7Arr[k3];
                        double d7m1 = d7m1Arr[k3];
                        int i1 = p_ll + i4;
                        int j1 = p_ll1 + i4;
                        int l1 = p_k1 + i4;
                        int i2 = p_k11 + i4;

                        double v1 = lerp(d6,
                                gx[i1] * d5 + gy[i1] * d9 + gz[i1] * d7,
                                gx[l1] * d5m1 + gy[l1] * d9 + gz[l1] * d7);
                        double v2 = lerp(d6,
                                gx[j1] * d5 + gy[j1] * d9m1 + gz[j1] * d7,
                                gx[i2] * d5m1 + gy[i2] * d9m1 + gz[i2] * d7);
                        double v3 = lerp(d6,
                                gx[i1 + 1] * d5 + gy[i1 + 1] * d9 + gz[i1 + 1] * d7m1,
                                gx[l1 + 1] * d5m1 + gy[l1 + 1] * d9 + gz[l1 + 1] * d7m1);
                        double v4 = lerp(d6,
                                gx[j1 + 1] * d5 + gy[j1 + 1] * d9m1 + gz[j1 + 1] * d7m1,
                                gx[i2 + 1] * d5m1 + gy[i2 + 1] * d9m1 + gz[i2 + 1] * d7m1);

                        double d11 = lerp(d10, v1, v2);
                        double d12 = lerp(d10, v3, v4);
                        out[xBase + k3 * 33 + j4] += lerp(d8Arr[k3], d11, d12) * invScale;
                    }
                }
            }
        }
    }

    private static void accumulateOctave3DMaskedCached(
            double[] out, int[] p, double[] gx, double[] gy, double[] gz,
            double xo, double d0, double xScaleOct, double invScale,
            long[] colMasks, long[] xMasks, Scratch sc) {
        int[] l4Arr = sc.l4Arr;
        int[] runIdArr = sc.runIdArr;
        double[] d9FirstArr = sc.d9FirstArr;
        double[] d9m1FirstArr = sc.d9m1FirstArr;
        double[] d10Arr = sc.d10Arr;
        int[] i4Arr = sc.i4Arr;
        double[] d7Arr = sc.d7Arr;
        double[] d7m1Arr = sc.d7m1Arr;
        double[] d8Arr = sc.d8Arr;

        for (int l2 = 0; l2 < 5; l2++) {
            if (xMasks[l2] == 0L) {
                continue;
            }
            double d5 = d0 + l2 * xScaleOct + xo;
            int i3 = (int) d5;
            if (d5 < i3) {
                i3--;
            }
            int j3 = i3 & 0xFF;
            d5 -= i3;
            double d6 = d5 * d5 * d5 * (d5 * (d5 * 6.0 - 15.0) + 10.0);
            double d5m1 = d5 - 1.0;
            int permX0 = p[j3];
            int permX1 = p[j3 + 1];
            int colBase = l2 * 5;

            for (int k3 = 0; k3 < 5; k3++) {
                long cm = colMasks[colBase + k3];
                if (cm == 0L) {
                    continue;
                }
                int i4 = i4Arr[k3];
                double d7 = d7Arr[k3];
                double d7m1 = d7m1Arr[k3];
                double d8 = d8Arr[k3];
                int outBase = (colBase + k3) * 33;

                int prevRun = 0;
                double v1 = 0.0, v2 = 0.0, v3 = 0.0, v4 = 0.0;
                while (cm != 0L) {
                    int j4 = Long.numberOfTrailingZeros(cm);
                    cm &= cm - 1L;
                    int r = runIdArr[j4];
                    if (r != prevRun) {
                        prevRun = r;
                        int l4 = l4Arr[j4];
                        double d9 = d9FirstArr[j4];
                        double d9m1 = d9m1FirstArr[j4];

                        int ll = permX0 + l4;
                        int i1 = p[ll] + i4;
                        int j1 = p[ll + 1] + i4;
                        int k1 = permX1 + l4;
                        int l1 = p[k1] + i4;
                        int i2 = p[k1 + 1] + i4;

                        v1 = lerp(d6,
                                gx[i1] * d5 + gy[i1] * d9 + gz[i1] * d7,
                                gx[l1] * d5m1 + gy[l1] * d9 + gz[l1] * d7);
                        v2 = lerp(d6,
                                gx[j1] * d5 + gy[j1] * d9m1 + gz[j1] * d7,
                                gx[i2] * d5m1 + gy[i2] * d9m1 + gz[i2] * d7);
                        v3 = lerp(d6,
                                gx[i1 + 1] * d5 + gy[i1 + 1] * d9 + gz[i1 + 1] * d7m1,
                                gx[l1 + 1] * d5m1 + gy[l1 + 1] * d9 + gz[l1 + 1] * d7m1);
                        v4 = lerp(d6,
                                gx[j1 + 1] * d5 + gy[j1 + 1] * d9m1 + gz[j1 + 1] * d7m1,
                                gx[i2 + 1] * d5m1 + gy[i2 + 1] * d9m1 + gz[i2 + 1] * d7m1);
                    }
                    double d10 = d10Arr[j4];
                    double d11 = lerp(d10, v1, v2);
                    double d12 = lerp(d10, v3, v4);
                    out[outBase + j4] += lerp(d8, d11, d12) * invScale;
                }
            }
        }
    }

    /** Exact vanilla 1.12.2 {@code ChunkGeneratorOverworld.generateHeightmap}. */
    public static double[] generateHeightmap(
            OctaveTables tables, Settings s, float[] biomeWeights,
            int chunkX, int chunkZ,
            float[] biomeBaseHeights, float[] biomeHeightVars, int biomeOffset) {
        int x = chunkX * 4;
        int z = chunkZ * 4;

        Scratch sc = SCRATCH.get();
        double[] depthRegion = sc.depthRegion;
        double[] mainRegion = sc.mainRegion;
        double[] minRegion = sc.minRegion;
        double[] maxRegion = sc.maxRegion;

        Arrays.fill(depthRegion, 0.0);
        accumulateOctaves2D(depthRegion,
                tables, Mc1122OverworldParams.DEPTH_OFFSET, Mc1122OverworldParams.DEPTH_OCTAVES,
                x, z, 5, 5, s.depthNoiseScaleX(), s.depthNoiseScaleZ(), sc);

        float f = s.coordinateScale();
        float f1 = s.heightScale();

        Arrays.fill(mainRegion, 0.0);
        accumulateOctaves3D(mainRegion,
                tables, Mc1122OverworldParams.MAIN_OFFSET, Mc1122OverworldParams.MAIN_OCTAVES,
                x, 0, z, 5, 33, 5,
                f / s.mainNoiseScaleX(), f1 / s.mainNoiseScaleY(), f / s.mainNoiseScaleZ(), sc);

        int anyFlags = buildDemandMasks(mainRegion, sc);
        if ((anyFlags & 1) != 0) {
            Arrays.fill(minRegion, 0.0);
            accumulateOctaves3DMasked5x33x5(minRegion,
                    tables, Mc1122OverworldParams.MIN_LIMIT_OFFSET, Mc1122OverworldParams.MIN_LIMIT_OCTAVES,
                    x, z, f, f1, f, sc.minColMasks, sc.minXMasks, sc.minZMasks, sc);
        }
        if ((anyFlags & 2) != 0) {
            Arrays.fill(maxRegion, 0.0);
            accumulateOctaves3DMasked5x33x5(maxRegion,
                    tables, Mc1122OverworldParams.MAX_LIMIT_OFFSET, Mc1122OverworldParams.MAX_LIMIT_OCTAVES,
                    x, z, f, f1, f, sc.maxColMasks, sc.maxXMasks, sc.maxZMasks, sc);
        }

        return assembleHeightmap(s, biomeWeights, biomeBaseHeights, biomeHeightVars, biomeOffset,
                depthRegion, mainRegion, minRegion, maxRegion);
    }

    private static int buildDemandMasks(double[] mainRegion, Scratch sc) {
        long[] minColMasks = sc.minColMasks;
        long[] maxColMasks = sc.maxColMasks;
        long[] minXMasks = sc.minXMasks;
        long[] maxXMasks = sc.maxXMasks;
        int[] minZMasks = sc.minZMasks;
        int[] maxZMasks = sc.maxZMasks;
        Arrays.fill(minZMasks, 0);
        Arrays.fill(maxZMasks, 0);

        long anyMin = 0L;
        long anyMax = 0L;
        for (int l2 = 0; l2 < 5; l2++) {
            long minX = 0L;
            long maxX = 0L;
            int zMaskBase = l2 * 33;
            for (int k3 = 0; k3 < 5; k3++) {
                int col = l2 * 5 + k3;
                int base = col * 33;
                long minC = 0L;
                long maxC = 0L;
                int zBit = 1 << k3;
                for (int j4 = 0; j4 < 33; j4++) {
                    double d4 = (mainRegion[base + j4] / 10.0 + 1.0) / 2.0;
                    if (!(d4 > 1.0)) {
                        minC |= (1L << j4);
                        minZMasks[zMaskBase + j4] |= zBit;
                    }
                    if (!(d4 < 0.0)) {
                        maxC |= (1L << j4);
                        maxZMasks[zMaskBase + j4] |= zBit;
                    }
                }
                minColMasks[col] = minC;
                maxColMasks[col] = maxC;
                minX |= minC;
                maxX |= maxC;
            }
            minXMasks[l2] = minX;
            maxXMasks[l2] = maxX;
            anyMin |= minX;
            anyMax |= maxX;
        }
        return (anyMin != 0L ? 1 : 0) | (anyMax != 0L ? 2 : 0);
    }

    private static double[] assembleHeightmap(
            Settings s, float[] biomeWeights,
            float[] biomeBaseHeights, float[] biomeHeightVars, int biomeOffset,
            double[] depthRegion, double[] mainRegion, double[] minRegion, double[] maxRegion) {
        double[] heightMap = new double[Mc1122OverworldParams.HEIGHTMAP_SIZE];
        int i = 0;
        int j = 0;

        float biomeDepthOffset = s.biomeDepthOffset();
        float biomeDepthWeight = s.biomeDepthWeight();
        float biomeScaleOffset = s.biomeScaleOffset();
        float biomeScaleWeight = s.biomeScaleWeight();
        boolean amplified = s.amplified();
        float baseSize = s.baseSize();
        float stretchY = s.stretchY();
        float lowerLimitScale = s.lowerLimitScale();
        float upperLimitScale = s.upperLimitScale();

        for (int k = 0; k < 5; k++) {
            for (int l = 0; l < 5; l++) {
                float f2 = 0.0F;
                float f3 = 0.0F;
                float f4 = 0.0F;
                float centerBase = biomeBaseHeights[biomeOffset + (k + 2) + (l + 2) * 10];

                for (int j1 = -2; j1 <= 2; j1++) {
                    int bRow = biomeOffset + (k + j1 + 2);
                    int wRow = j1 + 2;
                    for (int k1 = -2; k1 <= 2; k1++) {
                        int bIdx = bRow + (l + k1 + 2) * 10;
                        float b1Base = biomeBaseHeights[bIdx];
                        float b1Var = biomeHeightVars[bIdx];
                        float f5 = biomeDepthOffset + b1Base * biomeDepthWeight;
                        float f6 = biomeScaleOffset + b1Var * biomeScaleWeight;
                        if (amplified && f5 > 0.0F) {
                            f5 = 1.0F + f5 * 2.0F;
                            f6 = 1.0F + f6 * 4.0F;
                        }
                        float f7 = biomeWeights[wRow + (k1 + 2) * 5] / (f5 + 2.0F);
                        if (b1Base > centerBase) {
                            f7 /= 2.0F;
                        }
                        f2 += f6 * f7;
                        f3 += f5 * f7;
                        f4 += f7;
                    }
                }

                f2 /= f4;
                f3 /= f4;
                f2 = f2 * 0.9F + 0.1F;
                f3 = (f3 * 4.0F - 1.0F) / 8.0F;

                double d7 = depthRegion[j] / 8000.0;
                if (d7 < 0.0) {
                    d7 = -d7 * 0.3;
                }
                d7 = d7 * 3.0 - 2.0;
                if (d7 < 0.0) {
                    d7 /= 2.0;
                    if (d7 < -1.0) {
                        d7 = -1.0;
                    }
                    d7 /= 1.4;
                    d7 /= 2.0;
                } else {
                    if (d7 > 1.0) {
                        d7 = 1.0;
                    }
                    d7 /= 8.0;
                }

                j++;
                double d8 = f3;
                double d9 = f2;
                d8 += d7 * 0.2;
                d8 = d8 * baseSize / 8.0;
                double d0 = baseSize + d8 * 4.0;

                for (int l1 = 0; l1 < 33; l1++) {
                    double d1 = (l1 - d0) * stretchY * 128.0 / 256.0 / d9;
                    if (d1 < 0.0) {
                        d1 *= 4.0;
                    }
                    double d4 = (mainRegion[i] / 10.0 + 1.0) / 2.0;
                    double d5;
                    if (d4 < 0.0) {
                        d5 = minRegion[i] / lowerLimitScale - d1;
                    } else if (d4 > 1.0) {
                        d5 = maxRegion[i] / upperLimitScale - d1;
                    } else {
                        double d2 = minRegion[i] / lowerLimitScale;
                        double d3 = maxRegion[i] / upperLimitScale;
                        d5 = (d2 + (d3 - d2) * d4) - d1;
                    }
                    if (l1 > 29) {
                        double d6 = (l1 - 29) / 3.0F;
                        d5 = d5 * (1.0 - d6) + -10.0 * d6;
                    }
                    heightMap[i] = d5;
                    i++;
                }
            }
        }
        return heightMap;
    }

    /** Exact vanilla 1.12.2 {@code ChunkGeneratorOverworld.setBlocksInChunk} interpolation. */
    public static void setBlocksInChunk(
            double[] heightMap, int seaLevel, char stoneStateId, char oceanStateId,
            char[] primerOut, int primerOffset) {
        for (int i = 0; i < 4; i++) {
            int j = i * 5;
            int k = (i + 1) * 5;
            int iBase = i << 2;
            for (int l = 0; l < 4; l++) {
                int i1 = (j + l) * 33;
                int j1 = (j + l + 1) * 33;
                int k1 = (k + l) * 33;
                int l1 = (k + l + 1) * 33;
                int lBase = l << 2;

                for (int i2 = 0; i2 < 32; i2++) {
                    double d1 = heightMap[i1 + i2];
                    double d2 = heightMap[j1 + i2];
                    double d3 = heightMap[k1 + i2];
                    double d4 = heightMap[l1 + i2];
                    double n1 = heightMap[i1 + i2 + 1];
                    double n2 = heightMap[j1 + i2 + 1];
                    double n3 = heightMap[k1 + i2 + 1];
                    double n4 = heightMap[l1 + i2 + 1];

                    double maxAll = Math.max(Math.max(Math.max(d1, d2), Math.max(d3, d4)),
                            Math.max(Math.max(n1, n2), Math.max(n3, n4)));
                    int yBase = i2 << 3;

                    if (maxAll < -CELL_EPS) {
                        if (yBase >= seaLevel) {
                            continue;
                        }
                        if (yBase + 7 < seaLevel) {
                            fillCell(primerOut, primerOffset, iBase, lBase, yBase, oceanStateId);
                            continue;
                        }
                    } else {
                        double minAll = Math.min(Math.min(Math.min(d1, d2), Math.min(d3, d4)),
                                Math.min(Math.min(n1, n2), Math.min(n3, n4)));
                        if (minAll > CELL_EPS) {
                            fillCell(primerOut, primerOffset, iBase, lBase, yBase, stoneStateId);
                            continue;
                        }
                    }

                    fillMixedCell(d1, d2, d3, d4, n1, n2, n3, n4,
                            yBase, seaLevel, stoneStateId, oceanStateId,
                            primerOut, primerOffset, iBase, lBase);
                }
            }
        }
    }

    private static void fillMixedCell(
            double d1, double d2, double d3, double d4,
            double n1, double n2, double n3, double n4,
            int yBase, int seaLevel, char stoneStateId, char oceanStateId,
            char[] primerOut, int primerOffset, int iBase, int lBase) {
        double d5 = (n1 - d1) * 0.125;
        double d6 = (n2 - d2) * 0.125;
        double d7 = (n3 - d3) * 0.125;
        double d8 = (n4 - d4) * 0.125;

        for (int j2 = 0; j2 < 8; j2++) {
            double d10 = d1;
            double d11 = d2;
            double d12 = (d3 - d1) * 0.25;
            double d13 = (d4 - d2) * 0.25;
            int wy = yBase + j2;
            char belowSea = wy < seaLevel ? oceanStateId : 0;

            for (int k2 = 0; k2 < 4; k2++) {
                double d15 = d10;
                double d16 = (d11 - d10) * 0.25;
                d15 -= d16;
                int wxShift = (iBase + k2) << 12;

                for (int l2 = 0; l2 < 4; l2++) {
                    d15 += d16;
                    char state = d15 > 0.0 ? stoneStateId : belowSea;
                    if (state != 0) {
                        primerOut[primerOffset + (wxShift | ((lBase + l2) << 8) | wy)] = state;
                    }
                }
                d10 += d12;
                d11 += d13;
            }
            d1 += d5;
            d2 += d6;
            d3 += d7;
            d4 += d8;
        }
    }

    private static void fillCell(char[] primerOut, int primerOffset, int iBase, int lBase, int yBase, char state) {
        if (state == 0) {
            return;
        }
        int zBaseShift = lBase << 8;
        for (int k2 = 0; k2 < 4; k2++) {
            int xBase = primerOffset + (((iBase + k2) << 12) | zBaseShift) + yBase;
            for (int l2 = 0; l2 < 4; l2++) {
                int col = xBase + (l2 << 8);
                primerOut[col] = state;
                primerOut[col + 1] = state;
                primerOut[col + 2] = state;
                primerOut[col + 3] = state;
                primerOut[col + 4] = state;
                primerOut[col + 5] = state;
                primerOut[col + 6] = state;
                primerOut[col + 7] = state;
            }
        }
    }
}
