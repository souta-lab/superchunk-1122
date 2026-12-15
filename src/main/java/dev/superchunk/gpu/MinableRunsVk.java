package dev.superchunk.gpu;

import dev.superchunk.worldgen.MinableRuns;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.DoubleBuffer;
import java.nio.IntBuffer;

/**
 * Vulkan-compute evaluation of the {@link MinableRuns} sphere-run test
 * (q-superchunk-port-0215): the first kernel of the OpenCL → Vulkan
 * compute migration (design q-superchunk-port-0214 §5/§6).
 *
 * <p>The GLSL kernel is the <b>verbatim brute-force scan</b> of vanilla's
 * test {@code s + d*d < 1.0} with {@code d = (k + 0.5 - c) / r} in fp64 —
 * no closed-form estimate, no transcendentals — so on a shaderFloat64
 * device its results must match {@link MinableRuns#run} bit-for-bit
 * (lo/hi as exact integers). The packed-long result is carried as two
 * int32 lanes (design §6: no int64 dependency in GLSL).
 */
public final class MinableRunsVk {

    public static final int WORKGROUP_SIZE = 64;

    public static final String KERNEL_SOURCE = """
            #version 450
            layout(local_size_x = 64) in;
            layout(std430, binding = 0) readonly buffer InS { double s[]; };
            layout(std430, binding = 1) readonly buffer InC { double c[]; };
            layout(std430, binding = 2) readonly buffer InR { double r[]; };
            layout(std430, binding = 3) readonly buffer InMinMax { ivec2 minmax[]; };
            layout(std430, binding = 4) writeonly buffer OutRuns { ivec2 runs[]; };
            void main() {
                uint i = gl_GlobalInvocationID.x;
                if (i >= uint(s.length())) {
                    return;
                }
                double sv = s[i];
                double cv = c[i];
                double rv = r[i];
                int mn = minmax[i].x;
                int mx = minmax[i].y;
                int lo = mx + 1;
                int hi = mx;
                for (int k = mn; k <= mx; k++) {
                    double d = ((double(k) + 0.5) - cv) / rv;
                    if (sv + d * d < 1.0) {
                        if (k < lo) {
                            lo = k;
                        }
                        hi = k;
                    }
                }
                runs[i] = ivec2(lo, hi);
            }
            """;

    private MinableRunsVk() {
    }

    /**
     * Computes {@code MinableRuns.run(s[i], c[i], r[i], min[i], max[i])}
     * for every i on the GPU and returns the packed results
     * ({@code lo << 32 | hi}, same packing as {@link MinableRuns}).
     *
     * <p>Requires {@link VkComputeBackend#isAvailable()} and
     * {@link VkComputeBackend#isFp64()}; the fp64 requirement is what
     * makes the comparison bit-exact (design §5).
     */
    public static long[] computeRuns(double[] s, double[] c, double[] r, int[] min, int[] max) {
        int n = s.length;
        if (c.length != n || r.length != n || min.length != n || max.length != n) {
            throw new IllegalArgumentException("input length mismatch");
        }
        if (!VkComputeBackend.isAvailable()) {
            throw new IllegalStateException("Vulkan compute backend is not available");
        }
        if (!VkComputeBackend.isFp64()) {
            throw new IllegalStateException("bit-exact MinableRuns kernel requires shaderFloat64");
        }
        try (VkComputeProgram program = VkComputeProgram.fromSpirvResource(
                VkKernelSource.MINABLE_RUNS_SPV_RESOURCE, 5)) {
            VkComputeProgram.Buffer bS = program.createBuffer((long) n * Double.BYTES);
            VkComputeProgram.Buffer bC = program.createBuffer((long) n * Double.BYTES);
            VkComputeProgram.Buffer bR = program.createBuffer((long) n * Double.BYTES);
            VkComputeProgram.Buffer bMinMax = program.createBuffer((long) n * 2 * Integer.BYTES);
            VkComputeProgram.Buffer bOut = program.createBuffer((long) n * 2 * Integer.BYTES);

            program.write(bS, doubles(s));
            program.write(bC, doubles(c));
            program.write(bR, doubles(r));
            ByteBuffer minMax = direct(n * 2 * Integer.BYTES);
            IntBuffer mm = minMax.asIntBuffer();
            for (int i = 0; i < n; i++) {
                mm.put(min[i]).put(max[i]);
            }
            program.write(bMinMax, minMax);

            program.dispatch((n + WORKGROUP_SIZE - 1) / WORKGROUP_SIZE);

            ByteBuffer out = direct(n * 2 * Integer.BYTES);
            program.read(bOut, out);
            IntBuffer oi = out.asIntBuffer();
            long[] result = new long[n];
            for (int i = 0; i < n; i++) {
                int lo = oi.get(2 * i);
                int hi = oi.get(2 * i + 1);
                result[i] = (long) lo << 32 | (hi & 0xFFFFFFFFL);
            }
            return result;
        }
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
