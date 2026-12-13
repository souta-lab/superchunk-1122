#version 450
// =====================================================================
// SuperChunk 1.12.2 GPU backend — Nether/End blocks kernel,
// GLSL compute port of mc1122_nether_end_blocks
// (q-superchunk-port-0236; oracle: the .cl source and the Java CPU twin
// in NetherEndGpuBatcher at 62bb5a5).
//
// 1 invocation per (chunkIdx, cellX, cellZ, cellY) ->
// numChunks * (side-1) * (side-1) * (height-1) (256 Nether / 64 End).
// Each invocation trilinearly interpolates one cell (4x8x4 blocks in
// the Nether, 8x4x8 in the End) and writes ChunkPrimer data (one
// blockstate id per uint, index = x << 12 | z << 8 | y). As in the
// .cl original, every invocation also zeroes the y+128 slot, so the
// full 65536-entry primer is written by the kernel: vanilla Hell/End
// terrain overwrites y=0..127 completely and the bridge leaves
// y=128..255 of the live primer untouched (the kernel's own upper
// half is discarded there).
// =====================================================================

layout(local_size_x = 64) in;

layout(std430, binding = 0) readonly buffer Density { double density[]; };
layout(std430, binding = 1) writeonly buffer Primers { uint primers[]; };
layout(std430, binding = 2) readonly buffer NetherEndBlocksParams {
    int numChunks;
    int end;
    int lavaLevel;
    int solidId;
    int fluidId;
    int emptyId;
} P;

void main() {
    int side = (P.end != 0) ? 3 : 5;
    int height = (P.end != 0) ? 33 : 17;
    int sideCells = side - 1;
    int yCells = height - 1;
    int cells = sideCells * sideCells * yCells;
    int gid = int(gl_GlobalInvocationID.x);
    if (gid >= P.numChunks * cells) {
        return;
    }

    int chunk = gid / cells;
    int cell = gid % cells;
    int gx = cell / (sideCells * yCells);
    int gz = (cell / yCells) % sideCells;
    int gy = cell % yCells;

    int gridBase = chunk * side * side * height;
    int base = (gx * side + gz) * height + gy;
    int i0 = base;
    int i1 = base + height;
    int i2 = base + side * height;
    int i3 = i2 + height;

    precise double a = density[gridBase + i0];
    precise double b = density[gridBase + i1];
    precise double c = density[gridBase + i2];
    precise double d = density[gridBase + i3];

    int stepXZ = (P.end != 0) ? 8 : 4;
    int stepY = (P.end != 0) ? 4 : 8;
    double invXZ = (P.end != 0) ? 0.125 : 0.25;
    double invY = (P.end != 0) ? 0.25 : 0.125;

    precise double da = (density[gridBase + i0 + 1] - a) * invY;
    precise double db = (density[gridBase + i1 + 1] - b) * invY;
    precise double dc = (density[gridBase + i2 + 1] - c) * invY;
    precise double dd = (density[gridBase + i3 + 1] - d) * invY;

    int prBase = chunk * 65536;
    for (int y = 0; y < stepY; y++) {
        precise double left = a;
        precise double right = b;
        precise double dxLeft = (c - a) * invXZ;
        precise double dxRight = (d - b) * invXZ;
        int py = gy * stepY + y;
        for (int x = 0; x < stepXZ; x++) {
            precise double value = left;
            precise double dz = (right - left) * invXZ;
            for (int z = 0; z < stepXZ; z++) {
                int index = ((gx * stepXZ + x) << 12) | ((gz * stepXZ + z) << 8) | py;
                uint state = (value > 0.0) ? uint(P.solidId)
                        : ((P.end == 0 && py < P.lavaLevel) ? uint(P.fluidId) : uint(P.emptyId));
                primers[prBase + index] = state;
                // A fresh vanilla primer leaves y=128..255 at zero in both dimensions.
                primers[prBase + index + 128] = 0u;
                value += dz;
            }
            left += dxLeft;
            right += dxRight;
        }
        a += da;
        b += db;
        c += dc;
        d += dd;
    }
}
