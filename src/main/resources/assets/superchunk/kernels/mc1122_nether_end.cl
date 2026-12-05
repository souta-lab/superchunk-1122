// Minecraft 1.12.2 base terrain. Compile after mc1122_noise.cl.
// The first 40 octaves are the min (16), max (16), and main (8) noise tables.
// Nether supplies 17 vertical bias values computed with Java Math.cos.
// End supplies nine vanilla float island heights per chunk in x-major order.

__kernel void mc1122_nether_end_heightmap(
        int numChunks,
        int end,
        __global const int* chunkCoords,
        __global const uchar* perms,
        __global const real* offsets,
        __global const real* bias,
        __global real* density) {
    int side = end ? 3 : 5;
    int height = end ? 33 : 17;
    size_t gid = get_global_id(0);
    if (gid >= (size_t) numChunks * side * side) return;

    int column = gid % (side * side);
    int chunk = gid / (side * side);
    int gx = column / side;
    int gz = column % side;
    int x = chunkCoords[chunk * 2] * (side - 1);
    int z = chunkCoords[chunk * 2 + 1] * (side - 1);

    real main[33], lower[33], upper[33];
    real mainXZ = end ? REAL_C(1368.824) / REAL_C(80.0) : REAL_C(8.555150000000001);
    real mainY = end ? REAL_C(4.277575000000001) : REAL_C(34.2206);
    real limitXZ = end ? REAL_C(1368.824) : REAL_C(684.412);
    real limitY = end ? REAL_C(684.412) : REAL_C(2053.236);

    mc1122_octaves_3d_column(perms, offsets, 32, 8, x, 0, z, gx, gz, height,
            mainXZ, mainY, mainXZ, main);
    mc1122_octaves_3d_column(perms, offsets, 0, 16, x, 0, z, gx, gz, height,
            limitXZ, limitY, limitXZ, lower);
    mc1122_octaves_3d_column(perms, offsets, 16, 16, x, 0, z, gx, gz, height,
            limitXZ, limitY, limitXZ, upper);

    for (int y = 0; y < height; y++) {
        real slide = (main[y] / REAL_C(10.0) + REAL_C(1.0)) / REAL_C(2.0);
        real value = mc_clamped_lerp(lower[y] / REAL_C(512.0), upper[y] / REAL_C(512.0), slide);
        if (end) {
            value = value - REAL_C(8.0) + bias[gid];
            if (y > 14) {
                real top = (real) (y - 14) / REAL_C(64.0);
                value = value * (REAL_C(1.0) - top) + REAL_C(-3000.0) * top;
            }
            if (y < 8) {
                real bottom = (real) mc_java_float_div((float) (8 - y), 7.0f);
                value = value * (REAL_C(1.0) - bottom) + REAL_C(-30.0) * bottom;
            }
        } else {
            value -= bias[y];
            if (y > 13) {
                real top = (real) mc_java_float_div((float) (y - 13), 3.0f);
                value = value * (REAL_C(1.0) - top) + REAL_C(-10.0) * top;
            }
        }
        density[gid * height + y] = value;
    }
}

__kernel void mc1122_nether_end_blocks(
        int numChunks,
        int end,
        __global const real* density,
        int lavaLevel,
        ushort solidState,
        ushort fluidState,
        ushort emptyState,
        __global ushort* primers) {
    int side = end ? 3 : 5;
    int height = end ? 33 : 17;
    int sideCells = side - 1;
    int yCells = height - 1;
    int cells = sideCells * sideCells * yCells;
    size_t gid = get_global_id(0);
    if (gid >= (size_t) numChunks * cells) return;

    int chunk = gid / cells;
    int cell = gid % cells;
    int gx = cell / (sideCells * yCells);
    int gz = cell / yCells % sideCells;
    int gy = cell % yCells;
    __global const real* grid = density + chunk * side * side * height;
    int base = (gx * side + gz) * height + gy;
    int i0 = base, i1 = base + height, i2 = base + side * height, i3 = i2 + height;

    real a = grid[i0], b = grid[i1], c = grid[i2], d = grid[i3];
    int stepXZ = end ? 8 : 4;
    int stepY = end ? 4 : 8;
    real invXZ = end ? REAL_C(0.125) : REAL_C(0.25);
    real invY = end ? REAL_C(0.25) : REAL_C(0.125);
    real da = (grid[i0 + 1] - a) * invY, db = (grid[i1 + 1] - b) * invY;
    real dc = (grid[i2 + 1] - c) * invY, dd = (grid[i3 + 1] - d) * invY;
    __global ushort* primer = primers + (size_t) chunk * 65536;
    for (int y = 0; y < stepY; y++) {
        real left = a, right = b;
        real dxLeft = (c - a) * invXZ, dxRight = (d - b) * invXZ;
        int py = gy * stepY + y;
        for (int x = 0; x < stepXZ; x++) {
            real value = left;
            real dz = (right - left) * invXZ;
            for (int z = 0; z < stepXZ; z++) {
                int index = ((gx * stepXZ + x) << 12) | ((gz * stepXZ + z) << 8) | py;
                // The Nether writes the null-state ID above lava where density is negative.
                primer[index] = value > REAL_C(0.0) ? solidState
                        : (!end && py < lavaLevel ? fluidState : emptyState);
                // A fresh vanilla primer leaves y=128..255 at zero in both dimensions.
                primer[index + 128] = 0;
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
