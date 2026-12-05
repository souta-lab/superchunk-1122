// =====================================================================
// SuperChunk 1.12.2 GPU backend — Overworld Terrain Kernels
//
// Faithful op-for-op port of Minecraft 1.12.2 ChunkGeneratorOverworld:
//   - generateHeightmap(x * 4, 0, z * 4) -> 5 x 33 x 5 = 825 heightmap
//   - setBlocksInChunk(x, z, primer)     -> 16 x 256 x 16 = 65536 blocks
//
// Concatenated after mc1122_noise.cl by the host loader (no #include path
// quirks across OpenCL drivers).
//
// Packed world octave table layout (56 total octaves = 15,680 bytes):
//   [ 0 .. 15] minLimitPerlinNoise (16 octaves)
//   [16 .. 31] maxLimitPerlinNoise (16 octaves)
//   [32 .. 39] mainPerlinNoise     ( 8 octaves)
//   [40 .. 55] depthNoise          (16 octaves)
// =====================================================================

// ---------------------------------------------------------------------
// Kernel 1: mc1122_overworld_heightmap
//
// 1 work-item per (chunkIdx, gx, gz) column -> globalWorkSize = numChunks * 25.
// Output layout: heightMaps[chunkIdx * 825 + (gx * 5 + gz) * 33 + gy]
// matching vanilla's ChunkGeneratorOverworld.heightMap[825].
// ---------------------------------------------------------------------
__kernel void mc1122_overworld_heightmap(
        const int numChunks,
        __global const int* chunkCoords,         // [numChunks * 2]: {chunkX, chunkZ}
        __global const float* biomeBaseHeights,  // [numChunks * 100]: 10x10 grid per chunk
        __global const float* biomeHeightVars,   // [numChunks * 100]: 10x10 grid per chunk
        __global const float* biomeWeights,      // [25]: 10.0f / sqrt(i*i + j*j + 0.2f)
        __global const uchar* perms,             // [56 * 256]
        __global const real* coords,             // [56 * 3]
        const float coordinateScale,
        const float heightScale,
        const float upperLimitScale,
        const float lowerLimitScale,
        const float depthNoiseScaleX,
        const float depthNoiseScaleZ,
        const float mainNoiseScaleX,
        const float mainNoiseScaleY,
        const float mainNoiseScaleZ,
        const float baseSize,
        const float stretchY,
        const float biomeDepthWeight,
        const float biomeDepthOffset,
        const float biomeScaleWeight,
        const float biomeScaleOffset,
        const int isAmplified,
        __global real* heightMaps) {             // [numChunks * 825]
    int gid = (int) get_global_id(0);
    if (gid >= numChunks * 25) {
        return;
    }

    int chunkIdx = gid / 25;
    int colIdx = gid - chunkIdx * 25;
    int k = colIdx / 5;   // gx in [0..4]
    int l = colIdx - k * 5; // gz in [0..4]

    int xOff = chunkCoords[chunkIdx * 2 + 0] * 4;
    int zOff = chunkCoords[chunkIdx * 2 + 1] * 4;

    // 1) 5x5 biome smoothing (vanilla uses IEEE-754 float throughout this loop)
    __global const float* bBase = biomeBaseHeights + chunkIdx * 100;
    __global const float* bVar  = biomeHeightVars  + chunkIdx * 100;
    float centerBase = bBase[(k + 2) + (l + 2) * 10];

    float f2 = 0.0f;
    float f3 = 0.0f;
    float f4 = 0.0f;

    for (int j1 = -2; j1 <= 2; j1++) {
        for (int k1 = -2; k1 <= 2; k1++) {
            int bIdx = (k + j1 + 2) + (l + k1 + 2) * 10;
            float b1Base = bBase[bIdx];
            float b1Var  = bVar[bIdx];
            float f5 = biomeDepthOffset + b1Base * biomeDepthWeight;
            float f6 = biomeScaleOffset + b1Var  * biomeScaleWeight;
            if (isAmplified != 0 && f5 > 0.0f) {
                f5 = 1.0f + f5 * 2.0f;
                f6 = 1.0f + f6 * 4.0f;
            }
            float f7 = mc_java_float_div(biomeWeights[(j1 + 2) + (k1 + 2) * 5], f5 + 2.0f);
            if (b1Base > centerBase) {
                f7 /= 2.0f;
            }
            f2 += f6 * f7;
            f3 += f5 * f7;
            f4 += f7;
        }
    }

    f2 = mc_java_float_div(f2, f4);
    f3 = mc_java_float_div(f3, f4);
    f2 = f2 * 0.9f + 0.1f;
    f3 = (f3 * 4.0f - 1.0f) / 8.0f;

    // 2) 2D depthNoise (16 octaves, offset 40)
    real depthVal = mc1122_octaves_2d_sample(
            perms, coords, 40, 16,
            xOff, zOff, k, l,
            (real) depthNoiseScaleX, (real) depthNoiseScaleZ);

    real d7 = depthVal / REAL_C(8000.0);
    if (d7 < REAL_C(0.0)) {
        d7 = -d7 * REAL_C(0.3);
    }
    d7 = d7 * REAL_C(3.0) - REAL_C(2.0);
    if (d7 < REAL_C(0.0)) {
        d7 /= REAL_C(2.0);
        if (d7 < REAL_C(-1.0)) {
            d7 = REAL_C(-1.0);
        }
        d7 /= REAL_C(1.4);
        d7 /= REAL_C(2.0);
    } else {
        if (d7 > REAL_C(1.0)) {
            d7 = REAL_C(1.0);
        }
        d7 /= REAL_C(8.0);
    }

    real d8 = (real) f3;
    real d9 = (real) f2;
    d8 += d7 * REAL_C(0.2);
    d8 = d8 * (real) baseSize / REAL_C(8.0);
    real d0 = (real) baseSize + d8 * REAL_C(4.0);

    // 3) 3D octave columns (main=8 oct, minLimit=16 oct, maxLimit=16 oct)
    // Note: vanilla computes `f / mainNoiseScaleX` in Java `float`, then widens to `double`.
    real mainScaleX = (real) mc_java_float_div(coordinateScale, mainNoiseScaleX);
    real mainScaleY = (real) mc_java_float_div(heightScale, mainNoiseScaleY);
    real mainScaleZ = (real) mc_java_float_div(coordinateScale, mainNoiseScaleZ);
    real coordScaleR = (real) coordinateScale;
    real heightScaleR = (real) heightScale;

    real mainCol[33];
    real minCol[33];
    real maxCol[33];

    mc1122_octaves_3d_column(perms, coords, 32,  8, xOff, 0, zOff, k, l, 33, mainScaleX, mainScaleY, mainScaleZ, mainCol);
    mc1122_octaves_3d_column(perms, coords,  0, 16, xOff, 0, zOff, k, l, 33, coordScaleR, heightScaleR, coordScaleR, minCol);
    mc1122_octaves_3d_column(perms, coords, 16, 16, xOff, 0, zOff, k, l, 33, coordScaleR, heightScaleR, coordScaleR, maxCol);

    // 4) Combine into heightMap[chunkIdx * 825 + colIdx * 33 + l1]
    __global real* dst = heightMaps + chunkIdx * 825 + colIdx * 33;
    real lowerScaleR = (real) lowerLimitScale;
    real upperScaleR = (real) upperLimitScale;
    real stretchYR = (real) stretchY;

    for (int l1 = 0; l1 < 33; l1++) {
        real d1 = ((real) l1 - d0) * stretchYR * REAL_C(128.0) / REAL_C(256.0) / d9;
        if (d1 < REAL_C(0.0)) {
            d1 *= REAL_C(4.0);
        }

        real d2 = minCol[l1] / lowerScaleR;
        real d3 = maxCol[l1] / upperScaleR;
        real d4 = (mainCol[l1] / REAL_C(10.0) + REAL_C(1.0)) / REAL_C(2.0);
        real d5 = mc_clamped_lerp(d2, d3, d4) - d1;

        if (l1 > 29) {
            real d6 = (real) mc_java_float_div((float) (l1 - 29), 3.0f);
            d5 = d5 * (REAL_C(1.0) - d6) + REAL_C(-10.0) * d6;
        }
        dst[l1] = d5;
    }
}

// ---------------------------------------------------------------------
// Kernel 2: mc1122_overworld_blocks
//
// 1 work-item per (chunkIdx, cellX, cellZ, cellY) -> globalWorkSize = numChunks * 512.
// Each work-item trilinearly interpolates one 4 x 8 x 4 cell (128 blocks) and writes
// ChunkPrimer.data (`ushort`, index = x << 12 | z << 8 | y) in exact vanilla order.
// ---------------------------------------------------------------------
__kernel void mc1122_overworld_blocks(
        const int numChunks,
        __global const real* heightMaps,   // [numChunks * 825]
        const int seaLevel,
        const ushort stoneStateId,
        const ushort oceanStateId,
        __global ushort* primers) {        // [numChunks * 65536]
    int gid = (int) get_global_id(0);
    if (gid >= numChunks * 512) {
        return;
    }

    int chunkIdx = gid >> 9;
    int cellIdx  = gid & 511;
    int i  = cellIdx >> 7;          // 0..3 (X cell)
    int l  = (cellIdx >> 5) & 3;    // 0..3 (Z cell)
    int i2 = cellIdx & 31;          // 0..31 (Y cell)

    __global const real* hm = heightMaps + chunkIdx * 825;
    __global ushort* primer = primers + chunkIdx * 65536;

    int j = i * 5;
    int k = (i + 1) * 5;
    int i1 = (j + l) * 33;
    int j1 = (j + l + 1) * 33;
    int k1 = (k + l) * 33;
    int l1 = (k + l + 1) * 33;

    real d1 = hm[i1 + i2];
    real d2 = hm[j1 + i2];
    real d3 = hm[k1 + i2];
    real d4 = hm[l1 + i2];
    real d5 = (hm[i1 + i2 + 1] - d1) * REAL_C(0.125);
    real d6 = (hm[j1 + i2 + 1] - d2) * REAL_C(0.125);
    real d7 = (hm[k1 + i2 + 1] - d3) * REAL_C(0.125);
    real d8 = (hm[l1 + i2 + 1] - d4) * REAL_C(0.125);

    int baseX = i * 4;
    int baseY = i2 * 8;
    int baseZ = l * 4;

    for (int j2 = 0; j2 < 8; j2++) {
        real d10 = d1;
        real d11 = d2;
        real d12 = (d3 - d1) * REAL_C(0.25);
        real d13 = (d4 - d2) * REAL_C(0.25);
        int wy = baseY + j2;
        ushort belowSeaState = (wy < seaLevel) ? oceanStateId : (ushort) 0;

        for (int k2 = 0; k2 < 4; k2++) {
            real d15 = d10;
            real d16 = (d11 - d10) * REAL_C(0.25);
            d15 -= d16;
            int wxShift = (baseX + k2) << 12;

            for (int l2 = 0; l2 < 4; l2++) {
                d15 += d16;
                ushort state = (d15 > REAL_C(0.0)) ? stoneStateId : belowSeaState;
                primer[wxShift | ((baseZ + l2) << 8) | wy] = state;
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
