// =====================================================================
// SuperChunk 1.12.2 GPU backend — Nether/End heightmap (density) kernel,
// GLSL compute port of mc1122_nether_end_heightmap
// (q-superchunk-port-0236; oracle: the .cl source and the Java CPU twin
// in NetherEndGpuBatcher at 62bb5a5).
//
// Concatenated after mc1122_noise.glsl (which carries `#version 450`,
// the shared helpers and the perms/coords buffers at bindings 4/5).
// 1 invocation per (chunkIdx, gx, gz) column -> numChunks * side * side
// (side = 5 / height = 17 for the Nether, 3 / 33 for the End).
// Output: density[chunkIdx * side * side * height + column * height + y].
//
// Exactness notes (same RADV measures as the Overworld port, q-0216):
//  - The scale constants arrive as host-computed fp64 params, so the
//    one non-trivial division (1368.824 / 80.0 for the End main noise)
//    is the Java double result, identical to the CPU twin.
//  - slide uses mc_div (the backend's fp64 division is off by 1 ULP on
//    ~26% of random inputs); the /512 and /64 divisions are exact
//    power-of-two scalings but also go through the same shape.
//  - The float blends (y-13)/3, (8-y)/7 are Java float divisions in
//    vanilla; mc_java_float_div reproduces them bit-for-bit.
// =====================================================================

layout(local_size_x = 64) in;

layout(std430, binding = 0) readonly buffer ChunkCoords { int chunkCoords[]; };
layout(std430, binding = 1) readonly buffer Bias { double bias[]; };
layout(std430, binding = 2) writeonly buffer Density { double density[]; };
layout(std430, binding = 3) readonly buffer NetherEndParams {
    int numChunks;
    int end;
    double mainXZ;
    double mainY;
    double limitXZ;
    double limitY;
} P;

void main() {
    int side = (P.end != 0) ? 3 : 5;
    int height = (P.end != 0) ? 33 : 17;
    int gid = int(gl_GlobalInvocationID.x);
    if (gid >= P.numChunks * side * side) {
        return;
    }

    int column = gid % (side * side);
    int chunk = gid / (side * side);
    int gx = column / side;
    int gz = column % side;
    int x = chunkCoords[chunk * 2] * (side - 1);
    int z = chunkCoords[chunk * 2 + 1] * (side - 1);

    double mainCol[33];
    double lowerCol[33];
    double upperCol[33];

    mc1122_octaves_3d_column(32, 8, x, 0, z, gx, gz, height,
            P.mainXZ, P.mainY, P.mainXZ, mainCol);
    mc1122_octaves_3d_column(0, 16, x, 0, z, gx, gz, height,
            P.limitXZ, P.limitY, P.limitXZ, lowerCol);
    mc1122_octaves_3d_column(16, 16, x, 0, z, gx, gz, height,
            P.limitXZ, P.limitY, P.limitXZ, upperCol);

    int base = gid * height;
    for (int y = 0; y < height; y++) {
        precise double slide = mc_div(mc_div(mainCol[y], 10.0) + 1.0, 2.0);
        precise double value = mc_clamped_lerp(
                mc_div(lowerCol[y], 512.0), mc_div(upperCol[y], 512.0), slide);
        if (P.end != 0) {
            value = value - 8.0 + bias[chunk * 9 + column];
            if (y > 14) {
                precise double top = double(y - 14) / 64.0;
                value = value * (1.0 - top) + (-3000.0) * top;
            }
            if (y < 8) {
                precise double bottom = double(mc_java_float_div(float(8 - y), 7.0));
                value = value * (1.0 - bottom) + (-30.0) * bottom;
            }
        } else {
            value -= bias[y];
            if (y > 13) {
                precise double top = double(mc_java_float_div(float(y - 13), 3.0));
                value = value * (1.0 - top) + (-10.0) * top;
            }
        }
        density[base + y] = value;
    }
}
