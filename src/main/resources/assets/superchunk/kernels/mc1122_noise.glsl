#version 450
// =====================================================================
// SuperChunk 1.12.2 GPU backend — Vanilla 1.12.2 Perlin Octave Noise,
// GLSL compute port of mc1122_noise.cl (q-superchunk-port-0216).
//
// Op-for-op translation of the OpenCL fp64 source. Differences forced by
// the language, all exactness-preserving:
//  - `real` is `double` (fp64 path only; the fp32 path stays OpenCL-side
//    until it is retired, and bit-exact is claimed for fp64 only, design
//    q-0214 section 5).
//  - The Java `long` lfloor + `% 16777216L` pair is emulated in binary64
//    (mc_wrap_frac): 16777216 = 2^24, so the division, truncation,
//    product and subtraction are all exact in binary64 for |v| < 2^53,
//    and the result equals ((long)floor(v)) % 16777216L including sign.
//  - mc_java_float_div keeps the .cl definition: divide in binary64,
//    then round to float. (The .cl `volatile` round-trip was a workaround
//    for Intel NEO's OpenCL optimizer; GLSL->SPIR-V via shaderc does not
//    demote this shape, and the parity gate is the arbiter.)
//  - Permutation bytes are carried one-per-uint in an SSBO (no byte
//    addressing in GLSL SSBOs without extensions).
//  - The shader toolchain on the RX 6400 / RADV stack elides an
//    f64 -> f32 -> f64 conversion pair back to the un-narrowed double
//    (measured 2026-12-13: double(float(x)) returned x bit-for-bit in
//    65533/65536 random cases). mc_java_float_div therefore routes its
//    narrowed result through shared memory (mc_round_f32), which the
//    compiler cannot see through; with genuine float inputs the
//    divide-in-double-then-round shape is then bit-exact, including
//    when the caller widens the result back to double (0/65536 both
//    ways). Design q-0214 section 5's "fp32 division via the double
//    trick" only holds with this materialisation.
//  - fp64 division on the RX 6400 / RADV backend is NOT correctly
//    rounded (measured 2026-12-13: 16952/65536 random divisions off by
//    1 ULP, maxUlp=1; `precise` does not change it), and GLSL fma() is
//    lowered to separate mul+add there (18698/65536 differ from
//    Math.fma). All double divisions therefore go through mc_div(),
//    which reconstructs the correctly rounded quotient from the plain
//    (contraction-free) operations via a Dekker-split exact residual
//    (measured 0/65536 after correction). Design q-0214 section 5
//    anticipated driver-dependent rounding; this is its concrete form.
//  - Every floating-point accumulator and helper result is declared
//    `precise`: the .cl source builds with FP_CONTRACT OFF, and the
//    SPIR-V NoContraction decoration is the equivalent guarantee against
//    FMA contraction in the driver backend (measured 2026-12-13: without
//    it the RX 6400/RADV backend contracts the float biome loop and the
//    heightmap drifts ~1 float ULP in the 1/d9 factor).
//
// This chunk declares the shared octave-table buffers (bindings 4/5 of
// the heightmap program) and is concatenated in front of
// mc1122_overworld_heightmap.glsl by VkKernelSource.
// =====================================================================

layout(std430, binding = 4) readonly buffer Perms { uint perms[]; };
layout(std430, binding = 5) readonly buffer Coords { double coords[]; };

// Vanilla 1.12.2 NoiseGeneratorImproved gradient tables (exact order & signs).
const double MC1122_GRAD_X[16] = double[16](
    1.0, -1.0, 1.0, -1.0,
    1.0, -1.0, 1.0, -1.0,
    0.0, 0.0, 0.0, 0.0,
    1.0, 0.0, -1.0, 0.0
);
const double MC1122_GRAD_Y[16] = double[16](
    1.0, 1.0, -1.0, -1.0,
    0.0, 0.0, 0.0, 0.0,
    1.0, -1.0, 1.0, -1.0,
    1.0, -1.0, 1.0, -1.0
);
const double MC1122_GRAD_Z[16] = double[16](
    0.0, 0.0, 0.0, 0.0,
    1.0, 1.0, -1.0, -1.0,
    1.0, 1.0, -1.0, -1.0,
    0.0, 1.0, 0.0, -1.0
);

int permAt(int idx) {
    return int(perms[idx]);
}

int mc_floor_i(double v) {
    int i = int(v);
    return (v < double(i)) ? (i - 1) : i;
}

// (v - floor(v)) + double(((long)floor(v)) % 16777216L), computed exactly.
// 16777216.0 = 2^24, so multiplying by 2^-24 is bit-exact to dividing by 2^24.
double mc_wrap_frac(double v) {
    precise double f = floor(v);
    precise double frac = v - f;
    precise double q = trunc(f * 5.9604644775390625e-8);
    precise double w = f - q * 16777216.0;
    return frac + w;
}

void dekker_split(double x, out double hi, out double lo) {
    precise double t = 134217729.0 * x;
    hi = t - (t - x);
    lo = x - hi;
}

// Exact error of the rounded product p = x * y (Dekker TwoProduct):
// x * y == p + two_product_err(x, y, p) in exact arithmetic.
double two_product_err(double x, double y, double p) {
    double xh, xl, yh, yl;
    dekker_split(x, xh, xl);
    dekker_split(y, yh, yl);
    precise double e = ((xh * yh - p) + xh * yl + xl * yh) + xl * yl;
    return e;
}

// Correctly rounded a / b built from the backend's 1-ULP division:
// q0 = a/b (within 1 ULP), residual r = a - b*q0 computed exactly via
// the Dekker product error (a - b*q0's product term is exact by
// Sterbenz once q0 is within 1 ULP), one refinement step. Mirrors what
// an FMA-based correction would do on a backend with a true FMA.
precise double mc_div(double a, double b) {
    precise double q = a / b;
    precise double p = b * q;
    precise double e = two_product_err(b, q, p);
    precise double r = (a - p) - e;
    precise double q1 = r / b;
    return q + q1;
}

shared float mc_f32_scratch[64];

// Materialise a float value through shared memory so the compiler
// cannot elide a surrounding f64 -> f32 -> f64 conversion pair.
float mc_round_f32(float v) {
    mc_f32_scratch[gl_LocalInvocationIndex] = v;
    memoryBarrierShared();
    return mc_f32_scratch[gl_LocalInvocationIndex];
}

precise float mc_java_float_div(float numerator, float denominator) {
    precise double quotient = mc_div(double(numerator), double(denominator));
    return mc_round_f32(float(quotient));
}

precise double mc_fade(double t) {
    return t * t * t * (t * (t * 6.0 - 15.0) + 10.0);
}

precise double mc_lerp(double t, double a, double b) {
    return a + t * (b - a);
}

precise double mc_clamped_lerp(double lowerBnd, double upperBnd, double slide) {
    if (slide < 0.0) {
        return lowerBnd;
    }
    if (slide > 1.0) {
        return upperBnd;
    }
    return lowerBnd + (upperBnd - lowerBnd) * slide;
}

// Vanilla NoiseGeneratorImproved.grad(int, double, double, double)
// Equivalent to MC1122_GRAD_X[i]*x + MC1122_GRAD_Y[i]*y + MC1122_GRAD_Z[i]*z
// without constant-table lookups or fp64 multiplications.
precise double mc_grad(int hash, double x, double y, double z) {
    int i = hash & 15;
    double u = (i < 8) ? x : y;
    double v = (i < 4) ? y : ((i == 12 || i == 14) ? x : z);
    return (((i & 1) == 0) ? u : -u) + (((i & 2) == 0) ? v : -v);
}

// Vanilla NoiseGeneratorImproved.grad2(int, double, double)
precise double mc_grad2(int hash, double x, double z) {
    int i = hash & 15;
    return MC1122_GRAD_X[i] * x + MC1122_GRAD_Z[i] * z;
}

// Exact 1.12.2 NoiseGeneratorOctaves 2D sample (ySize == 1 path).
precise double mc1122_octaves_2d_sample(
        int octaveOffset,
        int octaves,
        int xOffset,
        int zOffset,
        int gx,
        int gz,
        double xScale,
        double zScale) {
    precise double sum = 0.0;
    precise double d3 = 1.0;
    precise double d16 = 1.0;

    for (int j = 0; j < octaves; j++) {
        int octIdx = octaveOffset + j;
        int pb = octIdx << 8;
        double xo = coords[octIdx * 3 + 0];
        double zo = coords[octIdx * 3 + 2];

        precise double d0 = double(xOffset) * d3 * xScale;
        precise double d2 = double(zOffset) * d3 * zScale;
        d0 = mc_wrap_frac(d0);
        d2 = mc_wrap_frac(d2);

        double xScaleOct = xScale * d3;
        double zScaleOct = zScale * d3;

        precise double d17 = d0 + double(gx) * xScaleOct + xo;
        int i6 = mc_floor_i(d17);
        int k2 = i6 & 0xFF;
        d17 -= double(i6);
        double d18 = mc_fade(d17);

        precise double d19 = d2 + double(gz) * zScaleOct + zo;
        int k6 = mc_floor_i(d19);
        int l6 = k6 & 0xFF;
        d19 -= double(k6);
        double d20 = mc_fade(d19);

        int i5 = permAt(pb + k2);
        int j5 = permAt(pb + (i5 & 0xFF)) + l6;
        int j_ = permAt(pb + ((k2 + 1) & 0xFF));
        int k5 = permAt(pb + (j_ & 0xFF)) + l6;

        precise double d14 = mc_lerp(
                d18,
                mc_grad2(permAt(pb + (j5 & 0xFF)), d17, d19),
                mc_grad(permAt(pb + (k5 & 0xFF)), d17 - 1.0, 0.0, d19));
        precise double d15 = mc_lerp(
                d18,
                mc_grad(permAt(pb + ((j5 + 1) & 0xFF)), d17, 0.0, d19 - 1.0),
                mc_grad(permAt(pb + ((k5 + 1) & 0xFF)), d17 - 1.0, 0.0, d19 - 1.0));
        precise double d21 = mc_lerp(d20, d14, d15);

        sum += d21 * d16;
        d3 *= 0.5;
        d16 *= 2.0;
    }

    return sum;
}

// Exact 1.12.2 NoiseGeneratorOctaves 3D column (ySize > 1 path),
// preserving the vanilla Y-cell cache (`if (j4 == 0 || l4 != k)`).
void mc1122_octaves_3d_column(
        int octaveOffset,
        int octaves,
        int xOffset,
        int yOffset,
        int zOffset,
        int gx,
        int gz,
        int ySize,
        double xScale,
        double yScale,
        double zScale,
        inout double outCol[33]) {
    for (int y = 0; y < ySize; y++) {
        outCol[y] = 0.0;
    }

    precise double d3 = 1.0;
    precise double invScale = 1.0;
    for (int oct = 0; oct < octaves; oct++) {
        int octIdx = octaveOffset + oct;
        int pb = octIdx << 8;
        double xo = coords[octIdx * 3 + 0];
        double yo = coords[octIdx * 3 + 1];
        double zo = coords[octIdx * 3 + 2];

        precise double d0 = double(xOffset) * d3 * xScale;
        precise double d1 = double(yOffset) * d3 * yScale;
        precise double d2 = double(zOffset) * d3 * zScale;
        d0 = mc_wrap_frac(d0);
        d2 = mc_wrap_frac(d2);

        double xScaleOct = xScale * d3;
        double yScaleOct = yScale * d3;
        double zScaleOct = zScale * d3;

        precise double d5 = d0 + double(gx) * xScaleOct + xo;
        int i3 = mc_floor_i(d5);
        int j3 = i3 & 0xFF;
        d5 -= double(i3);
        double d6 = mc_fade(d5);

        precise double d7 = d2 + double(gz) * zScaleOct + zo;
        int l3 = mc_floor_i(d7);
        int i4 = l3 & 0xFF;
        d7 -= double(l3);
        double d8 = mc_fade(d7);

        int prevL4 = -1;
        precise double v1 = 0.0;
        precise double v2 = 0.0;
        precise double v3 = 0.0;
        precise double v4 = 0.0;

        for (int j4 = 0; j4 < ySize; j4++) {
            precise double d9 = d1 + double(j4) * yScaleOct + yo;
            int k4 = mc_floor_i(d9);
            int l4 = k4 & 0xFF;
            d9 -= double(k4);
            double d10 = mc_fade(d9);

            if (j4 == 0 || l4 != prevL4) {
                prevL4 = l4;
                int ll = permAt(pb + j3) + l4;
                int i1 = permAt(pb + (ll & 0xFF)) + i4;
                int j1 = permAt(pb + ((ll + 1) & 0xFF)) + i4;
                int k1 = permAt(pb + ((j3 + 1) & 0xFF)) + l4;
                int l1 = permAt(pb + (k1 & 0xFF)) + i4;
                int i2 = permAt(pb + ((k1 + 1) & 0xFF)) + i4;

                v1 = mc_lerp(d6,
                        mc_grad(permAt(pb + (i1 & 0xFF)), d5, d9, d7),
                        mc_grad(permAt(pb + (l1 & 0xFF)), d5 - 1.0, d9, d7));
                v2 = mc_lerp(d6,
                        mc_grad(permAt(pb + (j1 & 0xFF)), d5, d9 - 1.0, d7),
                        mc_grad(permAt(pb + (i2 & 0xFF)), d5 - 1.0, d9 - 1.0, d7));
                v3 = mc_lerp(d6,
                        mc_grad(permAt(pb + ((i1 + 1) & 0xFF)), d5, d9, d7 - 1.0),
                        mc_grad(permAt(pb + ((l1 + 1) & 0xFF)), d5 - 1.0, d9, d7 - 1.0));
                v4 = mc_lerp(d6,
                        mc_grad(permAt(pb + ((j1 + 1) & 0xFF)), d5, d9 - 1.0, d7 - 1.0),
                        mc_grad(permAt(pb + ((i2 + 1) & 0xFF)), d5 - 1.0, d9 - 1.0, d7 - 1.0));
            }

            precise double d11 = mc_lerp(d10, v1, v2);
            precise double d12 = mc_lerp(d10, v3, v4);
            precise double d13 = mc_lerp(d8, d11, d12);
            outCol[j4] += d13 * invScale;
        }

        d3 *= 0.5;
        invScale *= 2.0;
    }
}
