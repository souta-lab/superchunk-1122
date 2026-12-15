package dev.superchunk.gpu;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Classpath loader for SuperChunk 1.12.2 GLSL compute kernel sources
 * (Vulkan path, q-superchunk-port-0216; counterpart of
 * the retired {@code Mc1122KernelSource} for the OpenCL path).
 */
public final class VkKernelSource {

    public static final String NOISE_RESOURCE = "assets/superchunk/kernels/mc1122_noise.glsl";
    public static final String HEIGHTMAP_RESOURCE = "assets/superchunk/kernels/mc1122_overworld_heightmap.glsl";
    public static final String BLOCKS_RESOURCE = "assets/superchunk/kernels/mc1122_overworld_blocks.glsl";
    public static final String NETHER_END_HEIGHTMAP_RESOURCE =
            "assets/superchunk/kernels/mc1122_nether_end_heightmap.glsl";
    public static final String NETHER_END_BLOCKS_RESOURCE =
            "assets/superchunk/kernels/mc1122_nether_end_blocks.glsl";
    public static final String MINABLE_RUNS_RESOURCE =
            "assets/superchunk/kernels/mc1122_minable_runs.glsl";

    public static final String HEIGHTMAP_SPV_RESOURCE =
            "assets/superchunk/kernels/mc1122_overworld_heightmap.spv";
    public static final String BLOCKS_SPV_RESOURCE =
            "assets/superchunk/kernels/mc1122_overworld_blocks.spv";
    public static final String NETHER_END_HEIGHTMAP_SPV_RESOURCE =
            "assets/superchunk/kernels/mc1122_nether_end_heightmap.spv";
    public static final String NETHER_END_BLOCKS_SPV_RESOURCE =
            "assets/superchunk/kernels/mc1122_nether_end_blocks.spv";
    public static final String MINABLE_RUNS_SPV_RESOURCE =
            "assets/superchunk/kernels/mc1122_minable_runs.spv";

    private VkKernelSource() {
    }

    /** Loads a precompiled SPIR-V binary from the classpath. */
    public static byte[] readSpirvResource(String resourcePath) {
        ClassLoader cl = VkKernelSource.class.getClassLoader();
        try (InputStream in = cl.getResourceAsStream(resourcePath)) {
            if (in == null) {
                throw new IllegalStateException("Missing SPIR-V kernel resource on classpath: " + resourcePath);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read SPIR-V kernel resource: " + resourcePath, e);
        }
    }

    /** Heightmap program source: shared noise chunk (with #version) + heightmap main. */
    public static String loadHeightmapProgramSource() {
        return readResource(NOISE_RESOURCE) + "\n" + readResource(HEIGHTMAP_RESOURCE);
    }

    /** Blocks program source: self-contained (own #version, no noise helpers). */
    public static String loadBlocksProgramSource() {
        return readResource(BLOCKS_RESOURCE);
    }

    /** Nether/End heightmap program source: shared noise chunk + nether/end main. */
    public static String loadNetherEndHeightmapProgramSource() {
        return readResource(NOISE_RESOURCE) + "\n" + readResource(NETHER_END_HEIGHTMAP_RESOURCE);
    }

    /** Nether/End blocks program source: self-contained (own #version, no noise helpers). */
    public static String loadNetherEndBlocksProgramSource() {
        return readResource(NETHER_END_BLOCKS_RESOURCE);
    }

    public static String readResource(String resourcePath) {
        ClassLoader cl = VkKernelSource.class.getClassLoader();
        try (InputStream in = cl.getResourceAsStream(resourcePath)) {
            if (in == null) {
                throw new IllegalStateException("Missing GLSL kernel resource on classpath: " + resourcePath);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read GLSL kernel resource: " + resourcePath, e);
        }
    }
}
