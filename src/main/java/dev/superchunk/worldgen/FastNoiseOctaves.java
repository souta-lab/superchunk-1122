package dev.superchunk.worldgen;

import dev.superchunk.gpu.Mc1122OverworldParams.OctaveTables;
import net.minecraft.world.gen.NoiseGeneratorImproved;
import net.minecraft.world.gen.NoiseGeneratorOctaves;

import java.lang.reflect.Field;
import java.util.Arrays;

/**
 * CPU-side optimised equivalent of vanilla 1.12.2 {@code NoiseGeneratorOctaves} /
 * {@code NoiseGeneratorImproved} (PLAN.md Phase 1A, {@code worldgen/FastNoiseOctaves}),
 * plus an air-cell-skipping variant of the {@code ChunkGeneratorOverworld.setBlocksInChunk}
 * interpolation.
 *
 * <p>Optimisations, all restricted to transformations that cannot change any
 * floating-point result (verified bit-exact against real vanilla generators and
 * against {@code dev.superchunk.gpu.Mc1122CpuReference} in {@code FastNoiseOctavesTest}):
 *
 * <ul>
 *   <li>Permutation tables are widened from {@code byte} to {@code int} once at
 *       construction, so the inner loops drop the per-lookup {@code & 0xFF} masking.</li>
 *   <li>Per-octave / per-x-column / per-z-row hoisting of pure integer permutation
 *       chain heads and of the {@code frac - 1.0} terms that vanilla recomputes on
 *       every inner iteration (the fade polynomials and coordinate expressions are
 *       kept in exactly vanilla's form and evaluation order — no incremental
 *       accumulation, no reassociation).</li>
 *   <li>The y-slice gradient cache vanilla itself uses in the 3D path
 *       (recompute the four x-lerped gradients only when the y cell changes).</li>
 *   <li>{@link #setBlocksInChunkAirSkipping}: whole 4x4x8 interpolation cells whose
 *       eight corner densities are all decisively negative above sea level are
 *       skipped without touching the primer, and individual air cells are never
 *       written. The target primer region must be zero-initialised (the vanilla
 *       {@code ChunkPrimer} default), in which case the result is identical to
 *       vanilla writing air into every such cell.</li>
 * </ul>
 *
 * <p>Instances are immutable and thread-safe; all generation state is local.
 */
public final class FastNoiseOctaves {

    private static final double[] GRAD_X = {1.0, -1.0, 1.0, -1.0, 1.0, -1.0, 1.0, -1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, -1.0, 0.0};
    private static final double[] GRAD_Y = {1.0, 1.0, -1.0, -1.0, 0.0, 0.0, 0.0, 0.0, 1.0, -1.0, 1.0, -1.0, 1.0, -1.0, 1.0, -1.0};
    private static final double[] GRAD_Z = {0.0, 0.0, 0.0, 0.0, 1.0, 1.0, -1.0, -1.0, 1.0, 1.0, -1.0, -1.0, 0.0, 1.0, 0.0, -1.0};

    /** Unsigned permutation values, flattened: octave o occupies [o*256, o*256+256). */
    private final int[] perms;
    /** Per-octave x/y/z coordinate offsets, flattened triples. */
    private final double[] coords;
    private final int octaves;

    /**
     * @param perms   flattened per-octave permutation tables; each entry is either a
     *                signed byte value (as stored by vanilla-derived tables) or an
     *                unsigned 0..255 value — both are normalised here
     * @param coords  flattened per-octave (x, y, z) offsets, length {@code octaves * 3}
     * @param octaves number of octaves; {@code perms.length} must be {@code octaves * 256}
     */
    public FastNoiseOctaves(int[] perms, double[] coords, int octaves) {
        if (perms.length != octaves * 256) {
            throw new IllegalArgumentException("perms length " + perms.length + " != " + (octaves * 256));
        }
        if (coords.length != octaves * 3) {
            throw new IllegalArgumentException("coords length " + coords.length + " != " + (octaves * 3));
        }
        this.perms = new int[perms.length];
        for (int i = 0; i < perms.length; i++) {
            this.perms[i] = perms[i] & 0xFF;
        }
        this.coords = coords.clone();
        this.octaves = octaves;
    }

    /** Builds an instance from a slice of the packed GPU-parity {@link OctaveTables}. */
    public static FastNoiseOctaves fromTables(OctaveTables tables, int octaveOffset, int octaves) {
        byte[] srcPerms = tables.perms();
        double[] srcCoords = tables.coords();
        int[] perms = new int[octaves * 256];
        for (int i = 0; i < perms.length; i++) {
            perms[i] = srcPerms[(octaveOffset << 8) + i] & 0xFF;
        }
        double[] coords = new double[octaves * 3];
        System.arraycopy(srcCoords, octaveOffset * 3, coords, 0, coords.length);
        return new FastNoiseOctaves(perms, coords, octaves);
    }

    private static final Field OCTAVES_FIELD = findField(NoiseGeneratorOctaves.class, "generatorCollection", "field_76307_a");
    private static final Field PERMUTATIONS_FIELD = findField(NoiseGeneratorImproved.class, "permutations", "field_76312_d");

    private static Field findField(Class<?> owner, String name, String alias) {
        try {
            Field f;
            try {
                f = owner.getDeclaredField(name);
            } catch (NoSuchFieldException missing) {
                f = owner.getDeclaredField(alias);
            }
            f.setAccessible(true);
            return f;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Captures the permutation tables and coordinate offsets of a live vanilla
     * {@code NoiseGeneratorOctaves} (exact-class instances only, mirroring the
     * guards used by the GPU terrain bridges), or returns null when the source
     * cannot be captured exactly.
     */
    public static FastNoiseOctaves fromVanilla(NoiseGeneratorOctaves source) {
        if (source == null || source.getClass() != NoiseGeneratorOctaves.class
                || OCTAVES_FIELD == null || PERMUTATIONS_FIELD == null) {
            return null;
        }
        try {
            NoiseGeneratorImproved[] octaveArray = (NoiseGeneratorImproved[]) OCTAVES_FIELD.get(source);
            int count = octaveArray.length;
            int[] perms = new int[count * 256];
            double[] coords = new double[count * 3];
            for (int o = 0; o < count; o++) {
                NoiseGeneratorImproved octave = octaveArray[o];
                if (octave == null || octave.getClass() != NoiseGeneratorImproved.class) {
                    return null;
                }
                int[] permutation = (int[]) PERMUTATIONS_FIELD.get(octave);
                // Vanilla stores the 256-entry table doubled (length 512); the
                // first 256 entries are the table itself (cf. OverworldGpuTerrain capture).
                if (permutation.length < 256) {
                    return null;
                }
                for (int i = 0; i < 256; i++) {
                    perms[(o << 8) + i] = permutation[i] & 0xFF;
                }
                coords[o * 3] = octave.xCoord;
                coords[o * 3 + 1] = octave.yCoord;
                coords[o * 3 + 2] = octave.zCoord;
            }
            return new FastNoiseOctaves(perms, coords, count);
        } catch (Throwable t) {
            return null;
        }
    }

    public int octaves() {
        return octaves;
    }

    private static long lfloor(double v) {
        long i = (long) v;
        return v < (double) i ? i - 1L : i;
    }

    private static double lerp(double t, double a, double b) {
        return a + t * (b - a);
    }

    private static double grad(int hash, double x, double y, double z) {
        int i = hash & 15;
        return GRAD_X[i] * x + GRAD_Y[i] * y + GRAD_Z[i] * z;
    }

    private static double grad2(int hash, double x, double z) {
        int i = hash & 15;
        return GRAD_X[i] * x + GRAD_Z[i] * z;
    }

    /**
     * Vanilla-shaped entry point with vanilla semantics: {@code out} is reused when
     * large enough (and zeroed first, as vanilla does), otherwise a new array is
     * allocated. Dispatches to the 2D kernel when {@code ySize == 1}, exactly the
     * specialisation the vanilla Overworld depth-noise call relies on.
     *
     * @return the filled array (possibly {@code out} itself)
     */
    public double[] generateNoiseOctaves(double[] out, int xOffset, int yOffset, int zOffset,
                                         int xSize, int ySize, int zSize,
                                         double xScale, double yScale, double zScale) {
        int needed = xSize * ySize * zSize;
        if (out == null || out.length < needed) {
            out = new double[needed];
        } else {
            Arrays.fill(out, 0, needed, 0.0);
        }
        if (ySize == 1) {
            accumulate2D(out, xOffset, zOffset, xSize, zSize, xScale, zScale);
        } else {
            accumulate3D(out, xOffset, yOffset, zOffset, xSize, ySize, zSize, xScale, yScale, zScale);
        }
        return out;
    }

    /** Fresh-array 2D generation (vanilla {@code ySize == 1} path). */
    public double[] generateOctaves2D(int xOffset, int zOffset, int xSize, int zSize,
                                      double xScale, double zScale) {
        double[] out = new double[xSize * zSize];
        accumulate2D(out, xOffset, zOffset, xSize, zSize, xScale, zScale);
        return out;
    }

    /** Fresh-array 3D generation (vanilla {@code ySize > 1} path). */
    public double[] generateOctaves3D(int xOffset, int yOffset, int zOffset,
                                      int xSize, int ySize, int zSize,
                                      double xScale, double yScale, double zScale) {
        double[] out = new double[xSize * ySize * zSize];
        accumulate3D(out, xOffset, yOffset, zOffset, xSize, ySize, zSize, xScale, yScale, zScale);
        return out;
    }

    private void accumulate2D(double[] out, int xOffset, int zOffset, int xSize, int zSize,
                              double xScale, double zScale) {
        double d3 = 1.0;

        for (int j = 0; j < octaves; j++) {
            int pBase = j << 8;
            double xo = coords[j * 3];
            double zo = coords[j * 3 + 2];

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
                // Hoisted per x-column: pure integer permutation chain heads and
                // the x fraction minus one (vanilla recomputes these per z step).
                int i5 = perms[pBase + k2];
                int j_ = perms[pBase + ((k2 + 1) & 0xFF)];
                double d17m1 = d17 - 1.0;

                for (int j6 = 0; j6 < zSize; j6++) {
                    double d19 = d2 + j6 * zScaleOct + zo;
                    int k6 = (int) d19;
                    if (d19 < k6) {
                        k6--;
                    }
                    int l6 = k6 & 0xFF;
                    d19 -= k6;
                    double d20 = d19 * d19 * d19 * (d19 * (d19 * 6.0 - 15.0) + 10.0);

                    int j5 = perms[pBase + i5] + l6;
                    int k5 = perms[pBase + j_] + l6;

                    double d14 = lerp(d18,
                            grad2(perms[pBase + (j5 & 0xFF)], d17, d19),
                            grad(perms[pBase + (k5 & 0xFF)], d17m1, 0.0, d19));
                    double d15 = lerp(d18,
                            grad(perms[pBase + ((j5 + 1) & 0xFF)], d17, 0.0, d19 - 1.0),
                            grad(perms[pBase + ((k5 + 1) & 0xFF)], d17m1, 0.0, d19 - 1.0));
                    double d21 = lerp(d20, d14, d15);
                    out[idx++] += d21 * d16;
                }
            }
            d3 /= 2.0;
        }
    }

    private void accumulate3D(double[] out, int xOffset, int yOffset, int zOffset,
                              int xSize, int ySize, int zSize,
                              double xScale, double yScale, double zScale) {
        double d3 = 1.0;

        for (int j = 0; j < octaves; j++) {
            int pBase = j << 8;
            double xo = coords[j * 3];
            double yo = coords[j * 3 + 1];
            double zo = coords[j * 3 + 2];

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
                // Hoisted per x-column: permutation chain heads for this column and
                // the x fraction minus one (recomputed per y-slice miss in vanilla).
                int permX0 = perms[pBase + j3];
                int permX1 = perms[pBase + ((j3 + 1) & 0xFF)];
                double d5m1 = d5 - 1.0;

                for (int k3 = 0; k3 < zSize; k3++) {
                    double d7 = d2 + k3 * zScaleOct + zo;
                    int l3 = (int) d7;
                    if (d7 < l3) {
                        l3--;
                    }
                    int i4 = l3 & 0xFF;
                    d7 -= l3;
                    double d8 = d7 * d7 * d7 * (d7 * (d7 * 6.0 - 15.0) + 10.0);
                    double d7m1 = d7 - 1.0;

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
                            double d9m1 = d9 - 1.0;
                            int ll = permX0 + l4;
                            int i1 = perms[pBase + (ll & 0xFF)] + i4;
                            int j1 = perms[pBase + ((ll + 1) & 0xFF)] + i4;
                            int k1 = permX1 + l4;
                            int l1 = perms[pBase + (k1 & 0xFF)] + i4;
                            int i2 = perms[pBase + ((k1 + 1) & 0xFF)] + i4;

                            v1 = lerp(d6,
                                    grad(perms[pBase + (i1 & 0xFF)], d5, d9, d7),
                                    grad(perms[pBase + (l1 & 0xFF)], d5m1, d9, d7));
                            v2 = lerp(d6,
                                    grad(perms[pBase + (j1 & 0xFF)], d5, d9m1, d7),
                                    grad(perms[pBase + (i2 & 0xFF)], d5m1, d9m1, d7));
                            v3 = lerp(d6,
                                    grad(perms[pBase + ((i1 + 1) & 0xFF)], d5, d9, d7m1),
                                    grad(perms[pBase + ((l1 + 1) & 0xFF)], d5m1, d9, d7m1));
                            v4 = lerp(d6,
                                    grad(perms[pBase + ((j1 + 1) & 0xFF)], d5, d9m1, d7m1),
                                    grad(perms[pBase + ((i2 + 1) & 0xFF)], d5m1, d9m1, d7m1));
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
    }

    /**
     * Air-cell-skipping equivalent of vanilla {@code ChunkGeneratorOverworld.setBlocksInChunk}
     * interpolation (same arithmetic and evaluation order as
     * {@code Mc1122CpuReference.setBlocksInChunk}).
     *
     * <p>The target region of {@code primerOut} must be zero-initialised: cells that
     * vanilla would fill with air (state 0) are left untouched instead of being
     * written. Whole 4x4x8 cells above sea level whose eight corner densities are
     * all below {@code -AIR_SKIP_BAND} are skipped outright — trilinear interpolation
     * is a convex combination of the corners, and the band is orders of magnitude
     * wider than the accumulated rounding error of the interpolation chain, so no
     * skipped cell can contain a positive density. Cells in the near-zero band are
     * always evaluated per sub-cell, exactly like vanilla.
     *
     * @return the number of whole cells skipped (64 sub-cells each)
     */
    public static int setBlocksInChunkAirSkipping(
            double[] heightMap, int seaLevel, char stoneStateId, char oceanStateId,
            char[] primerOut, int primerOffset) {
        int skippedCells = 0;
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
                        int wy = i2 * 8 + j2;
                        if (wy >= seaLevel) {
                            double cornerMax = Math.max(
                                    Math.max(d1, d2), Math.max(d3, d4));
                            double cornerMaxNext = Math.max(
                                    Math.max(d1 + d5, d2 + d6), Math.max(d3 + d7, d4 + d8));
                            if (Math.max(cornerMax, cornerMaxNext) < -AIR_SKIP_BAND) {
                                skippedCells++;
                                d1 += d5;
                                d2 += d6;
                                d3 += d7;
                                d4 += d8;
                                continue;
                            }
                        }
                        double d10 = d1;
                        double d11 = d2;
                        double d12 = (d3 - d1) * 0.25;
                        double d13 = (d4 - d2) * 0.25;
                        char belowSea = wy < seaLevel ? oceanStateId : 0;

                        for (int k2 = 0; k2 < 4; k2++) {
                            double d15 = d10;
                            double d16 = (d11 - d10) * 0.25;
                            d15 -= d16;
                            int wxShift = (i * 4 + k2) << 12;

                            for (int l2 = 0; l2 < 4; l2++) {
                                d15 += d16;
                                char state = d15 > 0.0 ? stoneStateId : belowSea;
                                if (state != 0) {
                                    primerOut[primerOffset + (wxShift | ((l * 4 + l2) << 8) | wy)] = state;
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
            }
        }
        return skippedCells;
    }

    /**
     * Densities at or below this (negated) bound at all eight corners of a cell
     * guarantee every interpolated sub-cell is air: the interpolation is a convex
     * combination of the corners and its accumulated rounding error for heightmap
     * magnitudes is below 1e-9, three-plus orders of magnitude under this band.
     */
    private static final double AIR_SKIP_BAND = 1.0e-3;
}
