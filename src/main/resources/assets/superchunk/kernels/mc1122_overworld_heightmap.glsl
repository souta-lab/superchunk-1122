// =====================================================================
// SuperChunk 1.12.2 GPU backend — Overworld heightmap kernel,
// GLSL compute port of mc1122_overworld_heightmap (q-superchunk-port-0216,
// optimized for Y-parallel workgroups in superchunk-optloop-1213).
//
// Concatenated after mc1122_noise.glsl (which carries `#version 450`,
// the shared helpers and the perms/coords buffers at bindings 4/5).
// 1 workgroup of 33 invocations per (chunkIdx, gx, gz) column ->
//   dispatch(numChunks * 25, 1, 1).
// Output: heightMaps[chunkIdx * 825 + (gx * 5 + gz) * 33 + gy].
// =====================================================================

layout(local_size_x = 33) in;

layout(std430, binding = 0) readonly buffer ChunkCoords { int chunkCoords[]; };
layout(std430, binding = 1) readonly buffer BiomeBase { float biomeBaseHeights[]; };
layout(std430, binding = 2) readonly buffer BiomeVar { float biomeHeightVars[]; };
layout(std430, binding = 3) readonly buffer BiomeWeights { float biomeWeights[]; };
layout(std430, binding = 6) writeonly buffer HeightMaps { double heightMaps[]; };
layout(std430, binding = 7) readonly buffer HeightmapParams {
    double mainScaleX;
    double mainScaleY;
    double mainScaleZ;
    double invLowerLimitScale;
    double invUpperLimitScale;
    double topBlend0;
    double topBlend1;
    int numChunks;
    int isAmplified;
    float coordinateScale;
    float heightScale;
    float upperLimitScale;
    float lowerLimitScale;
    float depthNoiseScaleX;
    float depthNoiseScaleZ;
    float baseSize;
    float stretchY;
    float biomeDepthWeight;
    float biomeDepthOffset;
    float biomeScaleWeight;
    float biomeScaleOffset;
} P;

const double POW2_NEG[16] = double[16](
    1.0,
    0.5,
    0.25,
    0.125,
    0.0625,
    0.03125,
    0.015625,
    0.0078125,
    0.00390625,
    0.001953125,
    0.0009765625,
    0.00048828125,
    0.000244140625,
    0.0001220703125,
    0.00006103515625,
    0.000030517578125
);

const double POW2_POS[16] = double[16](
    1.0,
    2.0,
    4.0,
    8.0,
    16.0,
    32.0,
    64.0,
    128.0,
    256.0,
    512.0,
    1024.0,
    2048.0,
    4096.0,
    8192.0,
    16384.0,
    32768.0
);

shared float s_bf2[25];
shared float s_bf3[25];
shared float s_bf4[25];
shared double s_depth[16];
shared double s_d0;
shared double s_d9;
shared int s_l4[33];
shared double s_v1[33];
shared double s_v2[33];
shared double s_v3[33];
shared double s_v4[33];

// Y-parallel exact 1.12.2 NoiseGeneratorOctaves 3D column (yOffset == 0, ySize == 33),
// preserving the vanilla Y-cell cache (`if (j4 == 0 || l4 != prevL4)`) bit-for-bit.
precise double eval_octaves_3d_y(
        int octaveOffset,
        int octaves,
        int xOffset,
        int zOffset,
        int gx,
        int gz,
        int y,
        double xScale,
        double yScale,
        double zScale) {
    precise double sum = 0.0;
    precise double d3 = 1.0;
    precise double invScale = 1.0;

    for (int oct = 0; oct < octaves; oct++) {
        int octIdx = octaveOffset + oct;
        int pb = octIdx << 8;
        double xo = coords[octIdx * 3 + 0];
        double yo = coords[octIdx * 3 + 1];
        double zo = coords[octIdx * 3 + 2];

        precise double d0 = mc_wrap_frac(double(xOffset) * d3 * xScale);
        precise double d2 = mc_wrap_frac(double(zOffset) * d3 * zScale);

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

        precise double d9 = double(y) * yScaleOct + yo;
        int k4 = mc_floor_i(d9);
        int l4 = k4 & 0xFF;
        d9 -= double(k4);
        double d10 = mc_fade(d9);

        s_l4[y] = l4;
        barrier();

        if (y == 0 || l4 != s_l4[y - 1]) {
            int ll = permAt(pb + j3) + l4;
            int i1 = permAt(pb + (ll & 0xFF)) + i4;
            int j1 = permAt(pb + ((ll + 1) & 0xFF)) + i4;
            int k1 = permAt(pb + ((j3 + 1) & 0xFF)) + l4;
            int l1 = permAt(pb + (k1 & 0xFF)) + i4;
            int i2 = permAt(pb + ((k1 + 1) & 0xFF)) + i4;

            s_v1[y] = mc_lerp(d6,
                    mc_grad(permAt(pb + (i1 & 0xFF)), d5, d9, d7),
                    mc_grad(permAt(pb + (l1 & 0xFF)), d5 - 1.0, d9, d7));
            s_v2[y] = mc_lerp(d6,
                    mc_grad(permAt(pb + (j1 & 0xFF)), d5, d9 - 1.0, d7),
                    mc_grad(permAt(pb + (i2 & 0xFF)), d5 - 1.0, d9 - 1.0, d7));
            s_v3[y] = mc_lerp(d6,
                    mc_grad(permAt(pb + ((i1 + 1) & 0xFF)), d5, d9, d7 - 1.0),
                    mc_grad(permAt(pb + ((l1 + 1) & 0xFF)), d5 - 1.0, d9, d7 - 1.0));
            s_v4[y] = mc_lerp(d6,
                    mc_grad(permAt(pb + ((j1 + 1) & 0xFF)), d5, d9 - 1.0, d7 - 1.0),
                    mc_grad(permAt(pb + ((i2 + 1) & 0xFF)), d5 - 1.0, d9 - 1.0, d7 - 1.0));
        }
        barrier();

        int src = y;
        while (src > 0 && s_l4[src - 1] == l4) {
            src--;
        }

        precise double d11 = mc_lerp(d10, s_v1[src], s_v2[src]);
        precise double d12 = mc_lerp(d10, s_v3[src], s_v4[src]);
        precise double d13 = mc_lerp(d8, d11, d12);
        sum += d13 * invScale;

        barrier();

        d3 *= 0.5;
        invScale *= 2.0;
    }

    return sum;
}

void main() {
    int colGlobal = int(gl_WorkGroupID.x);
    int y = int(gl_LocalInvocationID.x);

    int chunkIdx = colGlobal / 25;
    int colIdx = colGlobal - chunkIdx * 25;
    int k = colIdx / 5;     // gx in [0..4]
    int l = colIdx - k * 5; // gz in [0..4]

    int xOff = chunkCoords[chunkIdx * 2 + 0] * 4;
    int zOff = chunkCoords[chunkIdx * 2 + 1] * 4;

    // 1) 5x5 biome smoothing terms in parallel (threads 0..24)
    if (y < 25) {
        int j1 = (y / 5) - 2;
        int k1 = (y - (j1 + 2) * 5) - 2;
        int bOff = chunkIdx * 100;
        float centerBase = biomeBaseHeights[bOff + (k + 2) + (l + 2) * 10];
        int bIdx = bOff + (k + j1 + 2) + (l + k1 + 2) * 10;
        float b1Base = biomeBaseHeights[bIdx];
        float b1Var = biomeHeightVars[bIdx];
        precise float f5 = P.biomeDepthOffset + b1Base * P.biomeDepthWeight;
        precise float f6 = P.biomeScaleOffset + b1Var * P.biomeScaleWeight;
        if (P.isAmplified != 0 && f5 > 0.0) {
            f5 = 1.0 + f5 * 2.0;
            f6 = 1.0 + f6 * 4.0;
        }
        precise float f7 = float(mc_div(double(biomeWeights[(j1 + 2) + (k1 + 2) * 5]), double(f5 + 2.0)));
        if (b1Base > centerBase) {
            f7 *= 0.5;
        }
        s_bf2[y] = f6 * f7;
        s_bf3[y] = f5 * f7;
        s_bf4[y] = f7;
    }

    // 2) 2D depthNoise (16 octaves, offset 40) in parallel (threads 0..15)
    if (y < 16) {
        int octIdx = 40 + y;
        int pb = octIdx << 8;
        double xo = coords[octIdx * 3 + 0];
        double zo = coords[octIdx * 3 + 2];
        double d3 = POW2_NEG[y];
        double d16 = POW2_POS[y];
        double xScale = double(P.depthNoiseScaleX);
        double zScale = double(P.depthNoiseScaleZ);

        precise double d0 = mc_wrap_frac(double(xOff) * d3 * xScale);
        precise double d2 = mc_wrap_frac(double(zOff) * d3 * zScale);

        double xScaleOct = xScale * d3;
        double zScaleOct = zScale * d3;

        precise double d17 = d0 + double(k) * xScaleOct + xo;
        int i6 = mc_floor_i(d17);
        int k2 = i6 & 0xFF;
        d17 -= double(i6);
        double d18 = mc_fade(d17);

        precise double d19 = d2 + double(l) * zScaleOct + zo;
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
        s_depth[y] = d21 * d16;
    }

    barrier();

    // Exact-order sequential reductions on thread 0
    if (y == 0) {
        precise float f2 = 0.0;
        precise float f3 = 0.0;
        precise float f4 = 0.0;
        for (int idx = 0; idx < 25; idx++) {
            f2 += s_bf2[idx];
            f3 += s_bf3[idx];
            f4 += s_bf4[idx];
        }
        f2 = mc_java_float_div(f2, f4);
        f3 = mc_java_float_div(f3, f4);
        f2 = f2 * 0.9 + 0.1;
        f3 = (f3 * 4.0 - 1.0) * 0.125;

        precise double depthVal = 0.0;
        for (int idx = 0; idx < 16; idx++) {
            depthVal += s_depth[idx];
        }

        precise double d7 = mc_div(depthVal, 8000.0);
        if (d7 < 0.0) {
            d7 = -d7 * 0.3;
        }
        d7 = d7 * 3.0 - 2.0;
        if (d7 < 0.0) {
            d7 *= 0.5;
            if (d7 < -1.0) {
                d7 = -1.0;
            }
            d7 = mc_div(d7, 1.4);
            d7 *= 0.5;
        } else {
            if (d7 > 1.0) {
                d7 = 1.0;
            }
            d7 *= 0.125;
        }

        precise double d8 = double(f3);
        precise double d9 = double(f2);
        d8 += d7 * 0.2;
        d8 = (d8 * double(P.baseSize)) * 0.125;
        s_d0 = double(P.baseSize) + d8 * 4.0;
        s_d9 = d9;
    }

    barrier();

    // 3) 3D octave columns (main=8 oct, minLimit=16 oct, maxLimit=16 oct)
    double coordScaleR = double(P.coordinateScale);
    double heightScaleR = double(P.heightScale);

    precise double mainVal = eval_octaves_3d_y(
            32, 8, xOff, zOff, k, l, y, P.mainScaleX, P.mainScaleY, P.mainScaleZ);
    precise double minVal = eval_octaves_3d_y(
            0, 16, xOff, zOff, k, l, y, coordScaleR, heightScaleR, coordScaleR);
    precise double maxVal = eval_octaves_3d_y(
            16, 16, xOff, zOff, k, l, y, coordScaleR, heightScaleR, coordScaleR);

    // 4) Combine into heightMaps[chunkIdx * 825 + colIdx * 33 + y]
    precise double d0 = s_d0;
    precise double d9 = s_d9;
    precise double d1 = mc_div(((double(y) - d0) * double(P.stretchY) * 128.0) * 0.00390625, d9);
    if (d1 < 0.0) {
        d1 *= 4.0;
    }

    precise double d2 = (P.invLowerLimitScale != 0.0)
            ? (minVal * P.invLowerLimitScale)
            : mc_div(minVal, double(P.lowerLimitScale));
    precise double d3 = (P.invUpperLimitScale != 0.0)
            ? (maxVal * P.invUpperLimitScale)
            : mc_div(maxVal, double(P.upperLimitScale));
    precise double d4 = (mc_div(mainVal, 10.0) + 1.0) * 0.5;
    precise double d5 = mc_clamped_lerp(d2, d3, d4) - d1;

    if (y > 29) {
        precise double d6 = (y == 30) ? P.topBlend0 : ((y == 31) ? P.topBlend1 : 1.0);
        d5 = d5 * (1.0 - d6) + (-10.0) * d6;
    }

    heightMaps[chunkIdx * 825 + colIdx * 33 + y] = d5;
}
