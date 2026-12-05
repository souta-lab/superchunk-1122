package dev.superchunk.gpu;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Classpath loader for SuperChunk 1.12.2 OpenCL C kernel sources.
 */
public final class Mc1122KernelSource {

    public static final String NOISE_RESOURCE = "assets/superchunk/kernels/mc1122_noise.cl";
    public static final String OVERWORLD_RESOURCE = "assets/superchunk/kernels/mc1122_overworld.cl";

    public static final String NETHER_END_RESOURCE = "assets/superchunk/kernels/mc1122_nether_end.cl";

    private Mc1122KernelSource() {
    }

    /** Returns the concatenated OpenCL translation unit (noise + overworld terrain kernels). */
    public static String loadOverworldProgramSource() {
        return readResource(NOISE_RESOURCE) + "\n" + readResource(OVERWORLD_RESOURCE);
    }

    public static String loadNetherEndProgramSource() {
        return readResource(NOISE_RESOURCE) + "\n" + readResource(NETHER_END_RESOURCE);
    }

    public static String readResource(String resourcePath) {
        ClassLoader cl = Mc1122KernelSource.class.getClassLoader();
        try (InputStream in = cl.getResourceAsStream(resourcePath)) {
            if (in == null) {
                throw new IllegalStateException("Missing OpenCL kernel resource on classpath: " + resourcePath);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read OpenCL kernel resource: " + resourcePath, e);
        }
    }
}
