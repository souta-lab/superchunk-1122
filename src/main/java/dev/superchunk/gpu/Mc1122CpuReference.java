package dev.superchunk.gpu;

import dev.superchunk.gpu.Mc1122OverworldParams.OctaveTables;
import dev.superchunk.gpu.Mc1122OverworldParams.Settings;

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

    private static final double[] GRAD_X = {1.0, -1.0, 1.0, -1.0, 1.0, -1.0, 1.0, -1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, -1.0, 0.0};
    private static final double[] GRAD_Y = {1.0, 1.0, -1.0, -1.0, 0.0, 0.0, 0.0, 0.0, 1.0, -1.0, 1.0, -1.0, 1.0, -1.0, 1.0, -1.0};
    private static final double[] GRAD_Z = {0.0, 0.0, 0.0, 0.0, 1.0, 1.0, -1.0, -1.0, 1.0, 1.0, -1.0, -1.0, 0.0, 1.0, 0.0, -1.0};

    private Mc1122CpuReference() {
    }

    private static long lfloor(double v) {
        long i = (long) v;
        return v < (double) i ? i - 1L : i;
    }

    private static double lerp(double t, double a, double b) {
        return a + t * (b - a);
    }

    private static double clampedLerp(double lower, double upper, double slide) {
        if (slide < 0.0) {
            return lower;
        }
        return slide > 1.0 ? upper : lower + (upper - lower) * slide;
    }

    private static double grad(int hash, double x, double y, double z) {
        int i = hash & 15;
        return GRAD_X[i] * x + GRAD_Y[i] * y + GRAD_Z[i] * z;
    }

    private static double grad2(int hash, double x, double z) {
        int i = hash & 15;
        return GRAD_X[i] * x + GRAD_Z[i] * z;
    }

    /** Exact vanilla 1.12.2 {@code NoiseGeneratorOctaves.generateNoiseOctaves} (ySize == 1). */
    public static double[] generateOctaves2D(
            OctaveTables tables, int octaveOffset, int octaves,
            int xOffset, int zOffset, int xSize, int zSize,
            double xScale, double zScale) {
        double[] out = new double[xSize * zSize];
        byte[] perms = tables.perms();
        double[] coords = tables.coords();
        double d3 = 1.0;

        for (int j = 0; j < octaves; j++) {
            int slot = octaveOffset + j;
            int pBase = slot << 8;
            double xo = coords[slot * 3];
            double zo = coords[slot * 3 + 2];

            double d0 = xOffset * d3 * xScale;
            double d2 = zOffset * d3 * zScale;
            long k = lfloor(d0);
            long l = lfloor(d2);
            d0 -= k;
            d2 -= l;
            k %= 16777216L;
            l %= 16777216L;
            d0 += k;
            d2 += l;

            double xScaleOct = xScale * d3;
            double zScaleOct = zScale * d3;
            double d16 = 1.0 / d3;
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

                for (int j6 = 0; j6 < zSize; j6++) {
                    double d19 = d2 + j6 * zScaleOct + zo;
                    int k6 = (int) d19;
                    if (d19 < k6) {
                        k6--;
                    }
                    int l6 = k6 & 0xFF;
                    d19 -= k6;
                    double d20 = d19 * d19 * d19 * (d19 * (d19 * 6.0 - 15.0) + 10.0);

                    int i5 = perms[pBase + k2] & 0xFF;
                    int j5 = (perms[pBase + (i5 & 0xFF)] & 0xFF) + l6;
                    int j_ = perms[pBase + ((k2 + 1) & 0xFF)] & 0xFF;
                    int k5 = (perms[pBase + (j_ & 0xFF)] & 0xFF) + l6;

                    double d14 = lerp(d18,
                            grad2(perms[pBase + (j5 & 0xFF)] & 0xFF, d17, d19),
                            grad(perms[pBase + (k5 & 0xFF)] & 0xFF, d17 - 1.0, 0.0, d19));
                    double d15 = lerp(d18,
                            grad(perms[pBase + ((j5 + 1) & 0xFF)] & 0xFF, d17, 0.0, d19 - 1.0),
                            grad(perms[pBase + ((k5 + 1) & 0xFF)] & 0xFF, d17 - 1.0, 0.0, d19 - 1.0));
                    double d21 = lerp(d20, d14, d15);
                    out[idx++] += d21 * d16;
                }
            }
            d3 /= 2.0;
        }
        return out;
    }

    /** Exact vanilla 1.12.2 {@code NoiseGeneratorOctaves.generateNoiseOctaves} (ySize > 1). */
    public static double[] generateOctaves3D(
            OctaveTables tables, int octaveOffset, int octaves,
            int xOffset, int yOffset, int zOffset, int xSize, int ySize, int zSize,
            double xScale, double yScale, double zScale) {
        double[] out = new double[xSize * ySize * zSize];
        byte[] perms = tables.perms();
        double[] coords = tables.coords();
        double d3 = 1.0;

        for (int j = 0; j < octaves; j++) {
            int slot = octaveOffset + j;
            int pBase = slot << 8;
            double xo = coords[slot * 3];
            double yo = coords[slot * 3 + 1];
            double zo = coords[slot * 3 + 2];

            double d0 = xOffset * d3 * xScale;
            double d1 = yOffset * d3 * yScale;
            double d2 = zOffset * d3 * zScale;
            long k = lfloor(d0);
            long l = lfloor(d2);
            d0 -= k;
            d2 -= l;
            k %= 16777216L;
            l %= 16777216L;
            d0 += k;
            d2 += l;

            double xScaleOct = xScale * d3;
            double yScaleOct = yScale * d3;
            double zScaleOct = zScale * d3;
            double invScale = 1.0 / d3;

            int idx = 0;
            int prevL4 = -1;
            double v1 = 0.0, v2 = 0.0, v3 = 0.0, v4 = 0.0;

            for (int l2 = 0; l2 < xSize; l2++) {
                double d5 = d0 + l2 * xScaleOct + xo;
                int i3 = (int) d5;
                if (d5 < i3) {
                    i3--;
                }
                int j3 = i3 & 0xFF;
                d5 -= i3;
                double d6 = d5 * d5 * d5 * (d5 * (d5 * 6.0 - 15.0) + 10.0);

                for (int k3 = 0; k3 < zSize; k3++) {
                    double d7 = d2 + k3 * zScaleOct + zo;
                    int l3 = (int) d7;
                    if (d7 < l3) {
                        l3--;
                    }
                    int i4 = l3 & 0xFF;
                    d7 -= l3;
                    double d8 = d7 * d7 * d7 * (d7 * (d7 * 6.0 - 15.0) + 10.0);

                    for (int j4 = 0; j4 < ySize; j4++) {
                        double d9 = d1 + j4 * yScaleOct + yo;
                        int k4 = (int) d9;
                        if (d9 < k4) {
                            k4--;
                        }
                        int l4 = k4 & 0xFF;
                        d9 -= k4;
                        double d10 = d9 * d9 * d9 * (d9 * (d9 * 6.0 - 15.0) + 10.0);

                        if (j4 == 0 || l4 != prevL4) {
                            prevL4 = l4;
                            int ll = (perms[pBase + j3] & 0xFF) + l4;
                            int i1 = (perms[pBase + (ll & 0xFF)] & 0xFF) + i4;
                            int j1 = (perms[pBase + ((ll + 1) & 0xFF)] & 0xFF) + i4;
                            int k1 = (perms[pBase + ((j3 + 1) & 0xFF)] & 0xFF) + l4;
                            int l1 = (perms[pBase + (k1 & 0xFF)] & 0xFF) + i4;
                            int i2 = (perms[pBase + ((k1 + 1) & 0xFF)] & 0xFF) + i4;

                            v1 = lerp(d6,
                                    grad(perms[pBase + (i1 & 0xFF)] & 0xFF, d5, d9, d7),
                                    grad(perms[pBase + (l1 & 0xFF)] & 0xFF, d5 - 1.0, d9, d7));
                            v2 = lerp(d6,
                                    grad(perms[pBase + (j1 & 0xFF)] & 0xFF, d5, d9 - 1.0, d7),
                                    grad(perms[pBase + (i2 & 0xFF)] & 0xFF, d5 - 1.0, d9 - 1.0, d7));
                            v3 = lerp(d6,
                                    grad(perms[pBase + ((i1 + 1) & 0xFF)] & 0xFF, d5, d9, d7 - 1.0),
                                    grad(perms[pBase + ((l1 + 1) & 0xFF)] & 0xFF, d5 - 1.0, d9, d7 - 1.0));
                            v4 = lerp(d6,
                                    grad(perms[pBase + ((j1 + 1) & 0xFF)] & 0xFF, d5, d9 - 1.0, d7 - 1.0),
                                    grad(perms[pBase + ((i2 + 1) & 0xFF)] & 0xFF, d5 - 1.0, d9 - 1.0, d7 - 1.0));
                        }

                        double d11 = lerp(d10, v1, v2);
                        double d12 = lerp(d10, v3, v4);
                        double d13 = lerp(d8, d11, d12);
                        out[idx++] += d13 * invScale;
                    }
                }
            }
            d3 /= 2.0;
        }
        return out;
    }

    /** Exact vanilla 1.12.2 {@code ChunkGeneratorOverworld.generateHeightmap}. */
    public static double[] generateHeightmap(
            OctaveTables tables, Settings s, float[] biomeWeights,
            int chunkX, int chunkZ,
            float[] biomeBaseHeights, float[] biomeHeightVars, int biomeOffset) {
        int x = chunkX * 4;
        int z = chunkZ * 4;

        double[] depthRegion = generateOctaves2D(
                tables, Mc1122OverworldParams.DEPTH_OFFSET, Mc1122OverworldParams.DEPTH_OCTAVES,
                x, z, 5, 5, s.depthNoiseScaleX(), s.depthNoiseScaleZ());

        float f = s.coordinateScale();
        float f1 = s.heightScale();
        double[] mainRegion = generateOctaves3D(
                tables, Mc1122OverworldParams.MAIN_OFFSET, Mc1122OverworldParams.MAIN_OCTAVES,
                x, 0, z, 5, 33, 5,
                f / s.mainNoiseScaleX(), f1 / s.mainNoiseScaleY(), f / s.mainNoiseScaleZ());
        double[] minRegion = generateOctaves3D(
                tables, Mc1122OverworldParams.MIN_LIMIT_OFFSET, Mc1122OverworldParams.MIN_LIMIT_OCTAVES,
                x, 0, z, 5, 33, 5, f, f1, f);
        double[] maxRegion = generateOctaves3D(
                tables, Mc1122OverworldParams.MAX_LIMIT_OFFSET, Mc1122OverworldParams.MAX_LIMIT_OCTAVES,
                x, 0, z, 5, 33, 5, f, f1, f);

        double[] heightMap = new double[Mc1122OverworldParams.HEIGHTMAP_SIZE];
        int i = 0;
        int j = 0;

        for (int k = 0; k < 5; k++) {
            for (int l = 0; l < 5; l++) {
                float f2 = 0.0F;
                float f3 = 0.0F;
                float f4 = 0.0F;
                float centerBase = biomeBaseHeights[biomeOffset + (k + 2) + (l + 2) * 10];

                for (int j1 = -2; j1 <= 2; j1++) {
                    for (int k1 = -2; k1 <= 2; k1++) {
                        int bIdx = biomeOffset + (k + j1 + 2) + (l + k1 + 2) * 10;
                        float b1Base = biomeBaseHeights[bIdx];
                        float b1Var = biomeHeightVars[bIdx];
                        float f5 = s.biomeDepthOffset() + b1Base * s.biomeDepthWeight();
                        float f6 = s.biomeScaleOffset() + b1Var * s.biomeScaleWeight();
                        if (s.amplified() && f5 > 0.0F) {
                            f5 = 1.0F + f5 * 2.0F;
                            f6 = 1.0F + f6 * 4.0F;
                        }
                        float f7 = biomeWeights[(j1 + 2) + (k1 + 2) * 5] / (f5 + 2.0F);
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
                d8 = d8 * s.baseSize() / 8.0;
                double d0 = s.baseSize() + d8 * 4.0;

                for (int l1 = 0; l1 < 33; l1++) {
                    double d1 = (l1 - d0) * s.stretchY() * 128.0 / 256.0 / d9;
                    if (d1 < 0.0) {
                        d1 *= 4.0;
                    }
                    double d2 = minRegion[i] / s.lowerLimitScale();
                    double d3 = maxRegion[i] / s.upperLimitScale();
                    double d4 = (mainRegion[i] / 10.0 + 1.0) / 2.0;
                    double d5 = clampedLerp(d2, d3, d4) - d1;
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
            for (int l = 0; l < 4; l++) {
                int i1 = (j + l) * 33;
                int j1 = (j + l + 1) * 33;
                int k1 = (k + l) * 33;
                int l1 = (k + l + 1) * 33;

                for (int i2 = 0; i2 < 32; i2++) {
                    double d1 = heightMap[i1 + i2];
                    double d2 = heightMap[j1 + i2];
                    double d3 = heightMap[k1 + i2];
                    double d4 = heightMap[l1 + i2];
                    double d5 = (heightMap[i1 + i2 + 1] - d1) * 0.125;
                    double d6 = (heightMap[j1 + i2 + 1] - d2) * 0.125;
                    double d7 = (heightMap[k1 + i2 + 1] - d3) * 0.125;
                    double d8 = (heightMap[l1 + i2 + 1] - d4) * 0.125;

                    for (int j2 = 0; j2 < 8; j2++) {
                        double d10 = d1;
                        double d11 = d2;
                        double d12 = (d3 - d1) * 0.25;
                        double d13 = (d4 - d2) * 0.25;
                        int wy = i2 * 8 + j2;
                        char belowSea = wy < seaLevel ? oceanStateId : 0;

                        for (int k2 = 0; k2 < 4; k2++) {
                            double d15 = d10;
                            double d16 = (d11 - d10) * 0.25;
                            d15 -= d16;
                            int wxShift = (i * 4 + k2) << 12;

                            for (int l2 = 0; l2 < 4; l2++) {
                                d15 += d16;
                                char state = d15 > 0.0 ? stoneStateId : belowSea;
                                primerOut[primerOffset + (wxShift | ((l * 4 + l2) << 8) | wy)] = state;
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
            }
        }
    }
}
