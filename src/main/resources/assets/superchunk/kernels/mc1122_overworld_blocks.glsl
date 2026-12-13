#version 450
// =====================================================================
// SuperChunk 1.12.2 GPU backend — Overworld blocks kernel,
// GLSL compute port of mc1122_overworld_blocks (q-superchunk-port-0216,
// 1-bit stone-mask packed output in superchunk-optloop-1213).
//
// 1 invocation per (chunkIdx, cellX, cellZ, cellY) -> numChunks * 512.
// Each invocation trilinearly interpolates one 4 x 8 x 4 cell (128 blocks)
// in exact vanilla fp64 order and packs the 128 stone predicates (d15 > 0.0)
// into 4 uint32 words (one per local x = k2 in 0..3):
//   packedPrimers[(chunkIdx << 11) | (x << 7) | (l << 5) | i2]
// where bit (l2 * 8 + j2) is 1 iff (d15 > 0.0) at (x, l*4+l2, i2*8+j2).
// =====================================================================

layout(local_size_x = 64) in;

layout(std430, binding = 0) readonly buffer HeightMaps { double heightMaps[]; };
layout(std430, binding = 1) writeonly buffer PackedPrimers { uint packedPrimers[]; };
layout(std430, binding = 2) readonly buffer BlocksParams {
    int numChunks;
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

    uint mask0 = 0u;
    uint mask1 = 0u;
    uint mask2 = 0u;
    uint mask3 = 0u;

    for (int j2 = 0; j2 < 8; j2++) {
        precise double d10 = d1;
        precise double d11 = d2;
        precise double d12 = (d3 - d1) * 0.25;
        precise double d13 = (d4 - d2) * 0.25;

        // k2 = 0
        {
            precise double d15 = d10;
            precise double d16 = (d11 - d10) * 0.25;
            d15 -= d16;
            d15 += d16; if (d15 > 0.0) mask0 |= (1u << j2);
            d15 += d16; if (d15 > 0.0) mask0 |= (1u << (8 + j2));
            d15 += d16; if (d15 > 0.0) mask0 |= (1u << (16 + j2));
            d15 += d16; if (d15 > 0.0) mask0 |= (1u << (24 + j2));
            d10 += d12;
            d11 += d13;
        }
        // k2 = 1
        {
            precise double d15 = d10;
            precise double d16 = (d11 - d10) * 0.25;
            d15 -= d16;
            d15 += d16; if (d15 > 0.0) mask1 |= (1u << j2);
            d15 += d16; if (d15 > 0.0) mask1 |= (1u << (8 + j2));
            d15 += d16; if (d15 > 0.0) mask1 |= (1u << (16 + j2));
            d15 += d16; if (d15 > 0.0) mask1 |= (1u << (24 + j2));
            d10 += d12;
            d11 += d13;
        }
        // k2 = 2
        {
            precise double d15 = d10;
            precise double d16 = (d11 - d10) * 0.25;
            d15 -= d16;
            d15 += d16; if (d15 > 0.0) mask2 |= (1u << j2);
            d15 += d16; if (d15 > 0.0) mask2 |= (1u << (8 + j2));
            d15 += d16; if (d15 > 0.0) mask2 |= (1u << (16 + j2));
            d15 += d16; if (d15 > 0.0) mask2 |= (1u << (24 + j2));
            d10 += d12;
            d11 += d13;
        }
        // k2 = 3
        {
            precise double d15 = d10;
            precise double d16 = (d11 - d10) * 0.25;
            d15 -= d16;
            d15 += d16; if (d15 > 0.0) mask3 |= (1u << j2);
            d15 += d16; if (d15 > 0.0) mask3 |= (1u << (8 + j2));
            d15 += d16; if (d15 > 0.0) mask3 |= (1u << (16 + j2));
            d15 += d16; if (d15 > 0.0) mask3 |= (1u << (24 + j2));
        }

        d1 += d5;
        d2 += d6;
        d3 += d7;
        d4 += d8;
    }

    int outBase = (chunkIdx << 11) | (i << 9) | (l << 5) | i2;
    packedPrimers[outBase] = mask0;
    packedPrimers[outBase + 128] = mask1;
    packedPrimers[outBase + 256] = mask2;
    packedPrimers[outBase + 384] = mask3;
}
