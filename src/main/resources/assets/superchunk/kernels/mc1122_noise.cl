// =====================================================================
// SuperChunk 1.12.2 GPU backend — Vanilla 1.12.2 Perlin Octave Noise
//
// Faithful op-for-op port of Minecraft 1.12.2:
//   net.minecraft.world.gen.NoiseGeneratorImproved
//   net.minecraft.world.gen.NoiseGeneratorOctaves
//   net.minecraft.util.math.MathHelper (lfloor, clampedLerp)
//
// Precision-parameterized:
//   - Default (fp64): cl_khr_fp64 enabled, `real` == `double`.
//     With FP_CONTRACT OFF, output is bit-for-bit identical (0 ULP)
//     to vanilla 1.12.2 Java on IEEE-754 compliant OpenCL devices.
//   - -DUSE_FP32: `real` == `float` for GPUs without fp64.
// =====================================================================

#ifndef SC_MC1122_NOISE_CL
#define SC_MC1122_NOISE_CL

#ifndef SC_HOST_C_SHIM
#ifdef USE_FP32
typedef float  real;
#define REAL_C(x) ((float)(x))
#else
#pragma OPENCL EXTENSION cl_khr_fp64 : enable
typedef double real;
#define REAL_C(x) ((double)(x))
#endif

// Disable FMA contraction so multiply-adds match Java's two-rounding IEEE-754 semantics.
#pragma OPENCL FP_CONTRACT OFF
#endif

// Vanilla 1.12.2 NoiseGeneratorImproved gradient tables (exact order & signs).
__constant real MC1122_GRAD_X[16] = {
    REAL_C( 1.0), REAL_C(-1.0), REAL_C( 1.0), REAL_C(-1.0),
    REAL_C( 1.0), REAL_C(-1.0), REAL_C( 1.0), REAL_C(-1.0),
    REAL_C( 0.0), REAL_C( 0.0), REAL_C( 0.0), REAL_C( 0.0),
    REAL_C( 1.0), REAL_C( 0.0), REAL_C(-1.0), REAL_C( 0.0)
};
__constant real MC1122_GRAD_Y[16] = {
    REAL_C( 1.0), REAL_C( 1.0), REAL_C(-1.0), REAL_C(-1.0),
    REAL_C( 0.0), REAL_C( 0.0), REAL_C( 0.0), REAL_C( 0.0),
    REAL_C( 1.0), REAL_C(-1.0), REAL_C( 1.0), REAL_C(-1.0),
    REAL_C( 1.0), REAL_C(-1.0), REAL_C( 1.0), REAL_C(-1.0)
};
__constant real MC1122_GRAD_Z[16] = {
    REAL_C( 0.0), REAL_C( 0.0), REAL_C( 0.0), REAL_C( 0.0),
    REAL_C( 1.0), REAL_C( 1.0), REAL_C(-1.0), REAL_C(-1.0),
    REAL_C( 1.0), REAL_C( 1.0), REAL_C(-1.0), REAL_C(-1.0),
    REAL_C( 0.0), REAL_C( 1.0), REAL_C( 0.0), REAL_C(-1.0)
};

inline int mc_floor_i(real v) {
    int i = (int) v;
    return (v < (real) i) ? (i - 1) : i;
}

inline long mc_lfloor_l(real v) {
    long i = (long) v;
    return (v < (real) i) ? (i - 1L) : i;
}

// OpenCL float division can use an approximate reciprocal. In fp64 mode divide
// in binary64 before rounding to float, as required for the Java float intermediates.
// The volatile store is load-bearing: Intel NEO's optimizer pattern-matches the
// plain (float)((double)a / (double)b) shape and demotes it to an approximate
// native float division (measured 2026-12-05, probe-gpu4: ~29% of divisions and
// ~43% of biome-smoothing results off by 1 float ulp; -cl-opt-disable or the
// volatile round-trip both restore exactness). Do not remove it.
inline float mc_java_float_div(float numerator, float denominator) {
#ifdef USE_FP32
    return numerator / denominator;
#else
    volatile double quotient = (double) numerator / (double) denominator;
    return (float) quotient;
#endif
}

inline real mc_fade(real t) {
    return t * t * t * (t * (t * REAL_C(6.0) - REAL_C(15.0)) + REAL_C(10.0));
}

inline real mc_lerp(real t, real a, real b) {
    return a + t * (b - a);
}

inline real mc_clamped_lerp(real lowerBnd, real upperBnd, real slide) {
    if (slide < REAL_C(0.0)) {
        return lowerBnd;
    }
    if (slide > REAL_C(1.0)) {
        return upperBnd;
    }
    return lowerBnd + (upperBnd - lowerBnd) * slide;
}

// Vanilla NoiseGeneratorImproved.grad(int, double, double, double)
inline real mc_grad(int hash, real x, real y, real z) {
    int i = hash & 15;
    return MC1122_GRAD_X[i] * x + MC1122_GRAD_Y[i] * y + MC1122_GRAD_Z[i] * z;
}

// Vanilla NoiseGeneratorImproved.grad2(int, double, double)
// Note: GRAD_2X == GRAD_X and GRAD_2Z == GRAD_Z in vanilla 1.12.2.
inline real mc_grad2(int hash, real x, real z) {
    int i = hash & 15;
    return MC1122_GRAD_X[i] * x + MC1122_GRAD_Z[i] * z;
}

// ---------------------------------------------------------------------
// Exact 1.12.2 NoiseGeneratorOctaves 2D sample (ySize == 1 path).
//
// Computes noiseArray[gx * zSize + gz] for a single (gx, gz) grid point.
// perms:  octaves * 256 uchar table (perms[oct * 256 + (idx & 0xFF)] == permutations[idx]).
// coords: octaves * 3 double/real table ({xCoord, yCoord, zCoord} per octave).
// ---------------------------------------------------------------------
inline real mc1122_octaves_2d_sample(
        __global const uchar* perms,
        __global const real* coords,
        int octaveOffset,
        int octaves,
        int xOffset,
        int zOffset,
        int gx,
        int gz,
        real xScale,
        real zScale) {
    real sum = REAL_C(0.0);
    real d3 = REAL_C(1.0);

    for (int j = 0; j < octaves; j++) {
        int octIdx = octaveOffset + j;
        __global const uchar* p = perms + (octIdx << 8);
        real xo = coords[octIdx * 3 + 0];
        real zo = coords[octIdx * 3 + 2];

        real d0 = (real) xOffset * d3 * xScale;
        real d2 = (real) zOffset * d3 * zScale;
        long k = mc_lfloor_l(d0);
        long l = mc_lfloor_l(d2);
        d0 -= (real) k;
        d2 -= (real) l;
        k %= 16777216L;
        l %= 16777216L;
        d0 += (real) k;
        d2 += (real) l;

        real xScaleOct = xScale * d3;
        real zScaleOct = zScale * d3;
        real d16 = REAL_C(1.0) / d3;

        real d17 = d0 + (real) gx * xScaleOct + xo;
        int i6 = mc_floor_i(d17);
        int k2 = i6 & 0xFF;
        d17 -= (real) i6;
        real d18 = mc_fade(d17);

        real d19 = d2 + (real) gz * zScaleOct + zo;
        int k6 = mc_floor_i(d19);
        int l6 = k6 & 0xFF;
        d19 -= (real) k6;
        real d20 = mc_fade(d19);

        int i5 = (int) p[k2];
        int j5 = (int) p[i5 & 0xFF] + l6;
        int j_ = (int) p[(k2 + 1) & 0xFF];
        int k5 = (int) p[j_ & 0xFF] + l6;

        real d14 = mc_lerp(
                d18,
                mc_grad2((int) p[j5 & 0xFF], d17, d19),
                mc_grad((int) p[k5 & 0xFF], d17 - REAL_C(1.0), REAL_C(0.0), d19));
        real d15 = mc_lerp(
                d18,
                mc_grad((int) p[(j5 + 1) & 0xFF], d17, REAL_C(0.0), d19 - REAL_C(1.0)),
                mc_grad((int) p[(k5 + 1) & 0xFF], d17 - REAL_C(1.0), REAL_C(0.0), d19 - REAL_C(1.0)));
        real d21 = mc_lerp(d20, d14, d15);

        sum += d21 * d16;
        d3 /= REAL_C(2.0);
    }

    return sum;
}

// ---------------------------------------------------------------------
// Exact 1.12.2 NoiseGeneratorOctaves 3D column (ySize > 1 path, e.g. 33).
//
// Computes out[0..ySize-1] for a single (gx, gz) column, faithfully
// preserving the vanilla 1.12.2 Y-cell cache (`if (j4 == 0 || l4 != k)`)
// inside NoiseGeneratorImproved.populateNoiseArray.
// ---------------------------------------------------------------------
inline void mc1122_octaves_3d_column(
        __global const uchar* perms,
        __global const real* coords,
        int octaveOffset,
        int octaves,
        int xOffset,
        int yOffset,
        int zOffset,
        int gx,
        int gz,
        int ySize,
        real xScale,
        real yScale,
        real zScale,
        real* outCol) {
    for (int y = 0; y < ySize; y++) {
        outCol[y] = REAL_C(0.0);
    }

    real d3 = REAL_C(1.0);
    for (int oct = 0; oct < octaves; oct++) {
        int octIdx = octaveOffset + oct;
        __global const uchar* p = perms + (octIdx << 8);
        real xo = coords[octIdx * 3 + 0];
        real yo = coords[octIdx * 3 + 1];
        real zo = coords[octIdx * 3 + 2];

        real d0 = (real) xOffset * d3 * xScale;
        real d1 = (real) yOffset * d3 * yScale;
        real d2 = (real) zOffset * d3 * zScale;
        long k = mc_lfloor_l(d0);
        long l = mc_lfloor_l(d2);
        d0 -= (real) k;
        d2 -= (real) l;
        k %= 16777216L;
        l %= 16777216L;
        d0 += (real) k;
        d2 += (real) l;

        real xScaleOct = xScale * d3;
        real yScaleOct = yScale * d3;
        real zScaleOct = zScale * d3;
        real invScale = REAL_C(1.0) / d3;

        real d5 = d0 + (real) gx * xScaleOct + xo;
        int i3 = mc_floor_i(d5);
        int j3 = i3 & 0xFF;
        d5 -= (real) i3;
        real d6 = mc_fade(d5);

        real d7 = d2 + (real) gz * zScaleOct + zo;
        int l3 = mc_floor_i(d7);
        int i4 = l3 & 0xFF;
        d7 -= (real) l3;
        real d8 = mc_fade(d7);

        int prevL4 = -1;
        real v1 = REAL_C(0.0);
        real v2 = REAL_C(0.0);
        real v3 = REAL_C(0.0);
        real v4 = REAL_C(0.0);

        for (int j4 = 0; j4 < ySize; j4++) {
            real d9 = d1 + (real) j4 * yScaleOct + yo;
            int k4 = mc_floor_i(d9);
            int l4 = k4 & 0xFF;
            d9 -= (real) k4;
            real d10 = mc_fade(d9);

            if (j4 == 0 || l4 != prevL4) {
                prevL4 = l4;
                int ll = (int) p[j3] + l4;
                int i1 = (int) p[ll & 0xFF] + i4;
                int j1 = (int) p[(ll + 1) & 0xFF] + i4;
                int k1 = (int) p[(j3 + 1) & 0xFF] + l4;
                int l1 = (int) p[k1 & 0xFF] + i4;
                int i2 = (int) p[(k1 + 1) & 0xFF] + i4;

                v1 = mc_lerp(d6,
                        mc_grad((int) p[i1 & 0xFF], d5, d9, d7),
                        mc_grad((int) p[l1 & 0xFF], d5 - REAL_C(1.0), d9, d7));
                v2 = mc_lerp(d6,
                        mc_grad((int) p[j1 & 0xFF], d5, d9 - REAL_C(1.0), d7),
                        mc_grad((int) p[i2 & 0xFF], d5 - REAL_C(1.0), d9 - REAL_C(1.0), d7));
                v3 = mc_lerp(d6,
                        mc_grad((int) p[(i1 + 1) & 0xFF], d5, d9, d7 - REAL_C(1.0)),
                        mc_grad((int) p[(l1 + 1) & 0xFF], d5 - REAL_C(1.0), d9, d7 - REAL_C(1.0)));
                v4 = mc_lerp(d6,
                        mc_grad((int) p[(j1 + 1) & 0xFF], d5, d9 - REAL_C(1.0), d7 - REAL_C(1.0)),
                        mc_grad((int) p[(i2 + 1) & 0xFF], d5 - REAL_C(1.0), d9 - REAL_C(1.0), d7 - REAL_C(1.0)));
            }

            real d11 = mc_lerp(d10, v1, v2);
            real d12 = mc_lerp(d10, v3, v4);
            real d13 = mc_lerp(d8, d11, d12);
            outCol[j4] += d13 * invScale;
        }

        d3 /= REAL_C(2.0);
    }
}

#endif // SC_MC1122_NOISE_CL
