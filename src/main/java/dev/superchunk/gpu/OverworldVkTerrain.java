package dev.superchunk.gpu;

import dev.superchunk.gpu.Mc1122OverworldParams.OctaveTables;
import dev.superchunk.gpu.Mc1122OverworldParams.Settings;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/**
 * Vulkan-compute Overworld terrain generation (q-superchunk-port-0216):
 * runs the GLSL ports of {@code mc1122_overworld_heightmap} and
 * {@code mc1122_overworld_blocks} on {@link VkComputeBackend} and returns
 * fp64 heightmaps + block primers, so {@link Mc1122NoiseParity} can
 * gate the Vulkan path against {@link Mc1122CpuReference} bit-for-bit.
 * This is the production GPU path behind {@link GpuTerrainBatcher}
 * since the OpenCL retirement (q-superchunk-port-0216).
 *
 * <p>Requires {@link VkComputeBackend#isAvailable()} and
 * {@link VkComputeBackend#isFp64()}; bit-exactness is claimed for the
 * fp64 path only (design q-0214 section 5).
 */
public final class OverworldVkTerrain {

    private static final int WORKGROUP_SIZE = 64;

    public record BatchOutput(double[] heightMaps, char[] primers, long elapsedNanos) {
    }

    // Compiled programs are cached per VkDevice (shader compilation is
    // the dominant per-call cost); per-call buffers are destroyed after
    // each batch so the cached programs stay at zero live buffers
    // between calls and binding order is stable.
    private static VkComputeProgram heightmapProgram;
    private static VkComputeProgram blocksProgram;
    private static org.lwjgl.vulkan.VkDevice cachedDevice;

    private OverworldVkTerrain() {
    }

    // q-superchunk-port-0237: the two lazy getters must not evict each other.
    // Previously each getter called closePrograms() when its own program was
    // null, which destroyed the sibling program, so every generateBatch call
    // recompiled both GLSL programs with shaderc (~190 ms measured on
    // RX 6400) regardless of batch size. Now a device change closes both,
    // and each getter compiles only its own missing program.
    private static void ensureDevice() {
        org.lwjgl.vulkan.VkDevice device = VkComputeBackend.getDevice();
        if (cachedDevice != device) {
            closePrograms();
            cachedDevice = device;
        }
    }

    private static VkComputeProgram heightmapProgram() {
        ensureDevice();
        if (heightmapProgram == null) {
            heightmapProgram = VkComputeProgram.compile(VkKernelSource.loadHeightmapProgramSource(), 8);
        }
        return heightmapProgram;
    }

    private static VkComputeProgram blocksProgram() {
        ensureDevice();
        if (blocksProgram == null) {
            blocksProgram = VkComputeProgram.compile(VkKernelSource.loadBlocksProgramSource(), 3);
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

    private static void closePrograms() {
        if (heightmapProgram != null) {
            heightmapProgram.close();
            heightmapProgram = null;
        }
        if (blocksProgram != null) {
            blocksProgram.close();
            blocksProgram = null;
        }
        cachedDevice = null;
    }

    public static synchronized BatchOutput generateBatch(
            OctaveTables tables, Settings settings,
            int[] chunkCoords, float[] biomeBaseHeights, float[] biomeHeightVars,
            char stoneId, char waterId) {
        if (!VkComputeBackend.isAvailable()) {
            throw new IllegalStateException("Vulkan compute backend is not available");
        }
        if (!VkComputeBackend.isFp64()) {
            throw new IllegalStateException("bit-exact Overworld kernels require shaderFloat64");
        }
        int numChunks = chunkCoords.length / 2;
        long start = System.nanoTime();

        float[] weights = Mc1122OverworldParams.computeBiomeWeights();

        // ---- Heightmap program (8 storage buffers, creation order = binding) ----
        double[] heightMaps = new double[numChunks * Mc1122OverworldParams.HEIGHTMAP_SIZE];
        VkComputeProgram.Buffer bCoords = null;
        VkComputeProgram.Buffer bBase = null;
        VkComputeProgram.Buffer bVar = null;
        VkComputeProgram.Buffer bWeights = null;
        VkComputeProgram.Buffer bPerms = null;
        VkComputeProgram.Buffer bOctCoords = null;
        VkComputeProgram.Buffer bHeightMaps = null;
        VkComputeProgram.Buffer bParams = null;
        try {
            VkComputeProgram program = heightmapProgram();
            bCoords = program.createBuffer((long) chunkCoords.length * Integer.BYTES);
            bBase = program.createBuffer((long) biomeBaseHeights.length * Float.BYTES);
            bVar = program.createBuffer((long) biomeHeightVars.length * Float.BYTES);
            bWeights = program.createBuffer((long) weights.length * Float.BYTES);
            bPerms = program.createBuffer((long) tables.perms().length * Integer.BYTES);
            bOctCoords = program.createBuffer((long) tables.coords().length * Double.BYTES);
            bHeightMaps = program.createBuffer((long) heightMaps.length * Double.BYTES);
            bParams = program.createBuffer(17L * Integer.BYTES);

            program.write(bCoords, ints(chunkCoords));
            program.write(bBase, floats(biomeBaseHeights));
            program.write(bVar, floats(biomeHeightVars));
            program.write(bWeights, floats(weights));

            ByteBuffer permsBuf = direct(tables.perms().length * Integer.BYTES);
            IntBuffer pi = permsBuf.asIntBuffer();
            for (byte p : tables.perms()) {
                pi.put(p & 0xFF);
            }
            program.write(bPerms, permsBuf);
            program.write(bOctCoords, doubles(tables.coords()));

            ByteBuffer params = direct(17 * Integer.BYTES);
            IntBuffer ip = params.asIntBuffer();
            FloatBuffer fp = params.asFloatBuffer();
            ip.put(0, numChunks);
            ip.put(1, settings.amplified() ? 1 : 0);
            fp.put(2, settings.coordinateScale());
            fp.put(3, settings.heightScale());
            fp.put(4, settings.upperLimitScale());
            fp.put(5, settings.lowerLimitScale());
            fp.put(6, settings.depthNoiseScaleX());
            fp.put(7, settings.depthNoiseScaleZ());
            fp.put(8, settings.mainNoiseScaleX());
            fp.put(9, settings.mainNoiseScaleY());
            fp.put(10, settings.mainNoiseScaleZ());
            fp.put(11, settings.baseSize());
            fp.put(12, settings.stretchY());
            fp.put(13, settings.biomeDepthWeight());
            fp.put(14, settings.biomeDepthOffset());
            fp.put(15, settings.biomeScaleWeight());
            fp.put(16, settings.biomeScaleOffset());
            program.write(bParams, params);

            int groups = (numChunks * 25 + WORKGROUP_SIZE - 1) / WORKGROUP_SIZE;
            program.dispatch(groups);

            ByteBuffer out = direct(heightMaps.length * Double.BYTES);
            program.read(bHeightMaps, out);
            out.asDoubleBuffer().get(heightMaps);
        } finally {
            VkComputeProgram program = heightmapProgramOrNull();
            if (program != null) {
                destroyQuietly(program, bCoords);
                destroyQuietly(program, bBase);
                destroyQuietly(program, bVar);
                destroyQuietly(program, bWeights);
                destroyQuietly(program, bPerms);
                destroyQuietly(program, bOctCoords);
                destroyQuietly(program, bHeightMaps);
                destroyQuietly(program, bParams);
            }
        }

        // ---- Blocks program (3 storage buffers) ----
        char[] primers = new char[numChunks * Mc1122OverworldParams.PRIMER_SIZE];
        VkComputeProgram.Buffer bbHeightMaps = null;
        VkComputeProgram.Buffer bbPrimers = null;
        VkComputeProgram.Buffer bbParams = null;
        try {
            VkComputeProgram program = blocksProgram();
            bbHeightMaps = program.createBuffer((long) heightMaps.length * Double.BYTES);
            bbPrimers = program.createBuffer((long) primers.length * Integer.BYTES);
            bbParams = program.createBuffer(4L * Integer.BYTES);

            program.write(bbHeightMaps, doubles(heightMaps));

            ByteBuffer params = direct(4 * Integer.BYTES);
            IntBuffer ip = params.asIntBuffer();
            ip.put(0, numChunks);
            ip.put(1, settings.seaLevel());
            ip.put(2, stoneId);
            ip.put(3, waterId);
            program.write(bbParams, params);

            int groups = (numChunks * 512 + WORKGROUP_SIZE - 1) / WORKGROUP_SIZE;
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
                destroyQuietly(program, bbHeightMaps);
                destroyQuietly(program, bbPrimers);
                destroyQuietly(program, bbParams);
            }
        }

        return new BatchOutput(heightMaps, primers, System.nanoTime() - start);
    }

    private static ByteBuffer ints(int[] values) {
        ByteBuffer buf = direct(values.length * Integer.BYTES);
        buf.asIntBuffer().put(values);
        return buf;
    }

    private static ByteBuffer floats(float[] values) {
        ByteBuffer buf = direct(values.length * Float.BYTES);
        buf.asFloatBuffer().put(values);
        return buf;
    }

    private static ByteBuffer doubles(double[] values) {
        ByteBuffer buf = direct(values.length * Double.BYTES);
        DoubleBuffer db = buf.asDoubleBuffer();
        db.put(values);
        return buf;
    }

    private static ByteBuffer direct(int bytes) {
        return ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder());
    }
}
