#version 450
// =====================================================================
// SuperChunk 1.12.2 GPU backend — Overworld blocks kernel,
// GLSL compute port of mc1122_overworld_blocks (q-superchunk-port-0216).
//
// 1 invocation per (chunkIdx, cellX, cellZ, cellY) -> numChunks * 512.
// Each invocation trilinearly interpolates one 4 x 8 x 4 cell (128 blocks)
// and writes ChunkPrimer data (one blockstate id per uint,
// index = x << 12 | z << 8 | y) in exact vanilla order.
// =====================================================================

layout(local_size_x = 64) in;

layout(std430, binding = 0) readonly buffer HeightMaps { double heightMaps[]; };
layout(std430, binding = 1) writeonly buffer Primers { uint primers[]; };
layout(std430, binding = 2) readonly buffer BlocksParams {
    int numChunks;
    int seaLevel;
    int stoneId;
    int waterId;
} P;

void main() {
    int gid = int(gl_GlobalInvocationID.x);
    if (gid >= P.numChunks * 512) {
        return;
    }

    int chunkIdx = gid >> 9;
    int cellIdx = gid & 511;
    int i = cellIdx >> 7;        // 0..3 (X cell)
    int l = (cellIdx >> 5) & 3;  // 0..3 (Z cell)
    int i2 = cellIdx & 31;       // 0..31 (Y cell)

    int hmBase = chunkIdx * 825;
    int prBase = chunkIdx * 65536;

    int j = i * 5;
    int k = (i + 1) * 5;
    int i1 = (j + l) * 33;
    int j1 = (j + l + 1) * 33;
    int k1 = (k + l) * 33;
    int l1 = (k + l + 1) * 33;

    precise double d1 = heightMaps[hmBase + i1 + i2];
    precise double d2 = heightMaps[hmBase + j1 + i2];
    precise double d3 = heightMaps[hmBase + k1 + i2];
    precise double d4 = heightMaps[hmBase + l1 + i2];
    double d5 = (heightMaps[hmBase + i1 + i2 + 1] - d1) * 0.125;
    double d6 = (heightMaps[hmBase + j1 + i2 + 1] - d2) * 0.125;
    double d7 = (heightMaps[hmBase + k1 + i2 + 1] - d3) * 0.125;
    double d8 = (heightMaps[hmBase + l1 + i2 + 1] - d4) * 0.125;

    int baseX = i * 4;
    int baseY = i2 * 8;
    int baseZ = l * 4;

    for (int j2 = 0; j2 < 8; j2++) {
        precise double d10 = d1;
        precise double d11 = d2;
        precise double d12 = (d3 - d1) * 0.25;
        precise double d13 = (d4 - d2) * 0.25;
        int wy = baseY + j2;
        int belowSeaState = (wy < P.seaLevel) ? P.waterId : 0;

        for (int k2 = 0; k2 < 4; k2++) {
            precise double d15 = d10;
            precise double d16 = (d11 - d10) * 0.25;
            d15 -= d16;
            int wxShift = (baseX + k2) << 12;

            for (int l2 = 0; l2 < 4; l2++) {
                d15 += d16;
                int state = (d15 > 0.0) ? P.stoneId : belowSeaState;
                primers[prBase + (wxShift | ((baseZ + l2) << 8) | wy)] = uint(state);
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
