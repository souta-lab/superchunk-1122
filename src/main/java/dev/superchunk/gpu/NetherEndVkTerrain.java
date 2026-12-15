package dev.superchunk.gpu;

import dev.superchunk.gpu.Mc1122OverworldParams.OctaveTables;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.DoubleBuffer;
import java.nio.IntBuffer;

/**
 * Vulkan-compute Nether/End terrain generation (q-superchunk-port-0236):
 * runs the GLSL ports of {@code mc1122_nether_end_heightmap} and
 * {@code mc1122_nether_end_blocks} on {@link VkComputeBackend} and returns
 * fp64 density grids + block primers, so the bit-exact gate can compare
 * the Vulkan path against the Java CPU twin in {@link NetherEndGpuBatcher}
 * (itself gated against the vanilla generators). This is the production
 * GPU path behind {@link NetherEndGpuBatcher} since the OpenCL path was
 * retired in q-superchunk-port-0216.
 *
 * <p>Requires {@link VkComputeBackend#isAvailable()} and
 * {@link VkComputeBackend#isFp64()}; bit-exactness is claimed for the
 * fp64 path only (design q-0214 section 5).
 */
public final class NetherEndVkTerrain {

    private static final int WORKGROUP_SIZE = 64;

    public record BatchOutput(double[] densities, char[] primers, long elapsedNanos) {
    }

    // Compiled programs are cached per VkDevice, mirroring OverworldVkTerrain;
    // per-call buffers are destroyed after each batch. Each program tracks
    // its own device: when the backend was shut down and re-initialised
    // (new VkDevice), the stale program belongs to a destroyed device and
    // must be dropped WITHOUT close() — vkDeviceWaitIdle on a dead device
    // segfaults (measured 2026-12-13, hs_err in NetherEndVkTerrainLiveTest).
    private static VkComputeProgram heightmapProgram;
    private static VkComputeProgram blocksProgram;
    private static org.lwjgl.vulkan.VkDevice heightmapDevice;
    private static org.lwjgl.vulkan.VkDevice blocksDevice;

    private NetherEndVkTerrain() {
    }

    private static VkComputeProgram heightmapProgram() {
        org.lwjgl.vulkan.VkDevice device = VkComputeBackend.getDevice();
        if (heightmapProgram == null || heightmapDevice != device) {
            heightmapProgram = VkComputeProgram.fromSpirvResource(
                    VkKernelSource.NETHER_END_HEIGHTMAP_SPV_RESOURCE, 6);
            heightmapDevice = device;
        }
        return heightmapProgram;
    }

    private static VkComputeProgram blocksProgram() {
        org.lwjgl.vulkan.VkDevice device = VkComputeBackend.getDevice();
        if (blocksProgram == null || blocksDevice != device) {
            blocksProgram = VkComputeProgram.fromSpirvResource(
                    VkKernelSource.NETHER_END_BLOCKS_SPV_RESOURCE, 3);
            blocksDevice = device;
        }
        return blocksProgram;
    }

    private static VkComputeProgram heightmapProgramOrNull() {
        return heightmapProgram;
    }

    private static VkComputeProgram blocksProgramOrNull() {
        return blocksProgram;
    }

    private static void destroyQuietly(VkComputeProgram program, VkComputeProgram.Buffer buffer) {
        if (buffer != null) {
            program.destroyBuffer(buffer);
        }
    }

    /**
     * @param chunkCoords {@code [K * 2]} pairs of {@code (chunkX, chunkZ)}
     * @param end         false for Nether, true for End
     * @param bias        Nether: the 17 shared vertical bias values;
     *                    End: {@code [K * 9]} island heights in x-major order
     */
    public static synchronized BatchOutput generateBatch(
            OctaveTables tables, int[] chunkCoords, boolean end, double[] bias,
            int lavaLevel, char solidId, char fluidId, char emptyId) {
        if (!VkComputeBackend.isAvailable()) {
            throw new IllegalStateException("Vulkan compute backend is not available");
        }
        if (!VkComputeBackend.isFp64()) {
            throw new IllegalStateException("bit-exact Nether/End kernels require shaderFloat64");
        }
        int numChunks = chunkCoords.length / 2;
        int side = end ? NetherEndGpuBatcher.END_SIDE : NetherEndGpuBatcher.NETHER_SIDE;
        int height = end ? NetherEndGpuBatcher.END_HEIGHT : NetherEndGpuBatcher.NETHER_HEIGHT;
        int densitySize = side * side * height;
        long start = System.nanoTime();

        // ---- Heightmap program (6 storage buffers, creation order = binding) ----
        double[] densities = new double[numChunks * densitySize];
        VkComputeProgram.Buffer bCoords = null;
        VkComputeProgram.Buffer bBias = null;
        VkComputeProgram.Buffer bDensity = null;
        VkComputeProgram.Buffer bParams = null;
        VkComputeProgram.Buffer bPerms = null;
        VkComputeProgram.Buffer bOctCoords = null;
        try {
            VkComputeProgram program = heightmapProgram();
            bCoords = program.createBuffer((long) chunkCoords.length * Integer.BYTES);
            bBias = program.createBuffer((long) bias.length * Double.BYTES);
            bDensity = program.createBuffer((long) densities.length * Double.BYTES);
            bParams = program.createBuffer(40L);
            bPerms = program.createBuffer(
                    (long) NetherEndGpuBatcher.OCTAVES_USED * 256 * Integer.BYTES);
            bOctCoords = program.createBuffer(
                    (long) NetherEndGpuBatcher.OCTAVES_USED * 3 * Double.BYTES);

            program.write(bCoords, ints(chunkCoords));
            program.write(bBias, doubles(bias));

            ByteBuffer params = direct(40);
            IntBuffer ip = params.asIntBuffer();
            DoubleBuffer dp = params.asDoubleBuffer();
            ip.put(0, numChunks);
            ip.put(1, end ? 1 : 0);
            // Scale constants identical to the CPU twin in NetherEndGpuBatcher.
            dp.put(1, end ? 1368.824 / 80.0 : 8.555150000000001);
            dp.put(2, end ? 4.277575000000001 : 34.2206);
            dp.put(3, end ? 1368.824 : 684.412);
            dp.put(4, end ? 684.412 : 2053.236);
            program.write(bParams, params);

            ByteBuffer permsBuf = direct(NetherEndGpuBatcher.OCTAVES_USED * 256 * Integer.BYTES);
            IntBuffer pi = permsBuf.asIntBuffer();
            byte[] perms = tables.perms();
            for (int i = 0; i < NetherEndGpuBatcher.OCTAVES_USED * 256; i++) {
                pi.put(perms[i] & 0xFF);
            }
            program.write(bPerms, permsBuf);

            ByteBuffer coordsBuf = direct(NetherEndGpuBatcher.OCTAVES_USED * 3 * Double.BYTES);
            coordsBuf.asDoubleBuffer().put(tables.coords(), 0,
                    NetherEndGpuBatcher.OCTAVES_USED * 3);
            program.write(bOctCoords, coordsBuf);

            int groups = (numChunks * side * side + WORKGROUP_SIZE - 1) / WORKGROUP_SIZE;
            program.dispatch(groups);

            ByteBuffer out = direct(densities.length * Double.BYTES);
            program.read(bDensity, out);
            out.asDoubleBuffer().get(densities);
        } finally {
            VkComputeProgram program = heightmapProgramOrNull();
            if (program != null) {
                destroyQuietly(program, bCoords);
                destroyQuietly(program, bBias);
                destroyQuietly(program, bDensity);
                destroyQuietly(program, bParams);
                destroyQuietly(program, bPerms);
                destroyQuietly(program, bOctCoords);
            }
        }

        // ---- Blocks program (3 storage buffers) ----
        char[] primers = new char[numChunks * Mc1122OverworldParams.PRIMER_SIZE];
        VkComputeProgram.Buffer bbDensity = null;
        VkComputeProgram.Buffer bbPrimers = null;
        VkComputeProgram.Buffer bbParams = null;
        try {
            VkComputeProgram program = blocksProgram();
            bbDensity = program.createBuffer((long) densities.length * Double.BYTES);
            bbPrimers = program.createBuffer((long) primers.length * Integer.BYTES);
            bbParams = program.createBuffer(6L * Integer.BYTES);

            program.write(bbDensity, doubles(densities));

            ByteBuffer params = direct(6 * Integer.BYTES);
            IntBuffer ip = params.asIntBuffer();
            ip.put(0, numChunks);
            ip.put(1, end ? 1 : 0);
            ip.put(2, lavaLevel);
            ip.put(3, solidId);
            ip.put(4, fluidId);
            ip.put(5, emptyId);
            program.write(bbParams, params);

            int cells = (side - 1) * (side - 1) * (height - 1);
            int groups = (numChunks * cells + WORKGROUP_SIZE - 1) / WORKGROUP_SIZE;
            program.dispatch(groups);

            ByteBuffer out = direct(primers.length * Integer.BYTES);
            program.read(bbPrimers, out);
            IntBuffer oi = out.asIntBuffer();
            for (int i = 0; i < primers.length; i++) {
                primers[i] = (char) oi.get(i);
            }
        } finally {
            VkComputeProgram program = blocksProgramOrNull();
            if (program != null) {
                destroyQuietly(program, bbDensity);
                destroyQuietly(program, bbPrimers);
                destroyQuietly(program, bbParams);
            }
        }

        return new BatchOutput(densities, primers, System.nanoTime() - start);
    }

    private static ByteBuffer ints(int[] values) {
        ByteBuffer buf = direct(values.length * Integer.BYTES);
        buf.asIntBuffer().put(values);
        return buf;
    }

    private static ByteBuffer doubles(double[] values) {
        ByteBuffer buf = direct(values.length * Double.BYTES);
        buf.asDoubleBuffer().put(values);
        return buf;
    }

    private static ByteBuffer direct(int bytes) {
        return ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder());
    }
}
