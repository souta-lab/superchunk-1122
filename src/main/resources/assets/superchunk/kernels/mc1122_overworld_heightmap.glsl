// =====================================================================
// SuperChunk 1.12.2 GPU backend — Overworld heightmap kernel,
// GLSL compute port of mc1122_overworld_heightmap (q-superchunk-port-0216).
//
// Concatenated after mc1122_noise.glsl (which carries `#version 450`,
// the shared helpers and the perms/coords buffers at bindings 4/5).
// 1 invocation per (chunkIdx, gx, gz) column -> numChunks * 25.
// Output: heightMaps[chunkIdx * 825 + (gx * 5 + gz) * 33 + gy].
// =====================================================================

layout(local_size_x = 64) in;

layout(std430, binding = 0) readonly buffer ChunkCoords { int chunkCoords[]; };
layout(std430, binding = 1) readonly buffer BiomeBase { float biomeBaseHeights[]; };
layout(std430, binding = 2) readonly buffer BiomeVar { float biomeHeightVars[]; };
layout(std430, binding = 3) readonly buffer BiomeWeights { float biomeWeights[]; };
layout(std430, binding = 6) writeonly buffer HeightMaps { double heightMaps[]; };
layout(std430, binding = 7) readonly buffer HeightmapParams {
    int numChunks;
    int isAmplified;
    float coordinateScale;
    float heightScale;
    float upperLimitScale;
    float lowerLimitScale;
    float depthNoiseScaleX;
    float depthNoiseScaleZ;
    float mainNoiseScaleX;
    float mainNoiseScaleY;
    float mainNoiseScaleZ;
    float baseSize;
    float stretchY;
    float biomeDepthWeight;
    float biomeDepthOffset;
    float biomeScaleWeight;
    float biomeScaleOffset;
} P;

void main() {
    int gid = int(gl_GlobalInvocationID.x);
    if (gid >= P.numChunks * 25) {
        return;
    }

    int chunkIdx = gid / 25;
    int colIdx = gid - chunkIdx * 25;
    int k = colIdx / 5;     // gx in [0..4]
    int l = colIdx - k * 5; // gz in [0..4]

    int xOff = chunkCoords[chunkIdx * 2 + 0] * 4;
    int zOff = chunkCoords[chunkIdx * 2 + 1] * 4;

    // 1) 5x5 biome smoothing (vanilla uses IEEE-754 float throughout this loop)
    int bOff = chunkIdx * 100;
    float centerBase = biomeBaseHeights[bOff + (k + 2) + (l + 2) * 10];

    precise float f2 = 0.0;
    precise float f3 = 0.0;
    precise float f4 = 0.0;

    for (int j1 = -2; j1 <= 2; j1++) {
        for (int k1 = -2; k1 <= 2; k1++) {
            int bIdx = bOff + (k + j1 + 2) + (l + k1 + 2) * 10;
            float b1Base = biomeBaseHeights[bIdx];
            float b1Var = biomeHeightVars[bIdx];
            precise float f5 = P.biomeDepthOffset + b1Base * P.biomeDepthWeight;
            precise float f6 = P.biomeScaleOffset + b1Var * P.biomeScaleWeight;
            if (P.isAmplified != 0 && f5 > 0.0) {
                f5 = 1.0 + f5 * 2.0;
                f6 = 1.0 + f6 * 4.0;
            }
            precise float f7 = mc_java_float_div(biomeWeights[(j1 + 2) + (k1 + 2) * 5], f5 + 2.0);
            if (b1Base > centerBase) {
                f7 /= 2.0;
            }
            f2 += f6 * f7;
            f3 += f5 * f7;
            f4 += f7;
        }
    }

    f2 = mc_java_float_div(f2, f4);
    f3 = mc_java_float_div(f3, f4);
    f2 = f2 * 0.9 + 0.1;
    f3 = (f3 * 4.0 - 1.0) / 8.0;

    // 2) 2D depthNoise (16 octaves, offset 40)
    precise double depthVal = mc1122_octaves_2d_sample(
            40, 16,
            xOff, zOff, k, l,
            double(P.depthNoiseScaleX), double(P.depthNoiseScaleZ));

    precise double d7 = mc_div(depthVal, 8000.0);
    if (d7 < 0.0) {
        d7 = -d7 * 0.3;
    }
    d7 = d7 * 3.0 - 2.0;
    if (d7 < 0.0) {
        d7 = mc_div(d7, 2.0);
        if (d7 < -1.0) {
            d7 = -1.0;
        }
        d7 = mc_div(d7, 1.4);
        d7 = mc_div(d7, 2.0);
    } else {
        if (d7 > 1.0) {
            d7 = 1.0;
        }
        d7 = mc_div(d7, 8.0);
    }

    precise double d8 = double(f3);
    precise double d9 = double(f2);
    d8 += d7 * 0.2;
    d8 = mc_div(d8 * double(P.baseSize), 8.0);
    precise double d0 = double(P.baseSize) + d8 * 4.0;

    // 3) 3D octave columns (main=8 oct, minLimit=16 oct, maxLimit=16 oct)
    // Note: vanilla computes `f / mainNoiseScaleX` in Java `float`, then widens to `double`.
    double mainScaleX = double(mc_java_float_div(P.coordinateScale, P.mainNoiseScaleX));
    double mainScaleY = double(mc_java_float_div(P.heightScale, P.mainNoiseScaleY));
    double mainScaleZ = double(mc_java_float_div(P.coordinateScale, P.mainNoiseScaleZ));
    double coordScaleR = double(P.coordinateScale);
    double heightScaleR = double(P.heightScale);

    double mainCol[33];
    double minCol[33];
    double maxCol[33];

    mc1122_octaves_3d_column(32, 8, xOff, 0, zOff, k, l, 33, mainScaleX, mainScaleY, mainScaleZ, mainCol);
    mc1122_octaves_3d_column(0, 16, xOff, 0, zOff, k, l, 33, coordScaleR, heightScaleR, coordScaleR, minCol);
    mc1122_octaves_3d_column(16, 16, xOff, 0, zOff, k, l, 33, coordScaleR, heightScaleR, coordScaleR, maxCol);

    // 4) Combine into heightMaps[chunkIdx * 825 + colIdx * 33 + l1]
    int dstBase = chunkIdx * 825 + colIdx * 33;
    double lowerScaleR = double(P.lowerLimitScale);
    double upperScaleR = double(P.upperLimitScale);
    double stretchYR = double(P.stretchY);

    for (int l1 = 0; l1 < 33; l1++) {
        precise double d1 = mc_div(mc_div((double(l1) - d0) * stretchYR * 128.0, 256.0), d9);
        if (d1 < 0.0) {
            d1 *= 4.0;
        }

        precise double d2 = mc_div(minCol[l1], lowerScaleR);
        precise double d3 = mc_div(maxCol[l1], upperScaleR);
        precise double d4 = mc_div(mc_div(mainCol[l1], 10.0) + 1.0, 2.0);
        precise double d5 = mc_clamped_lerp(d2, d3, d4) - d1;

        if (l1 > 29) {
            precise double d6 = double(mc_java_float_div(float(l1 - 29), 3.0));
            d5 = d5 * (1.0 - d6) + (-10.0) * d6;
        }
        heightMaps[dstBase + l1] = d5;
    }
}
