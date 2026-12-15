package dev.superchunk.gpu;

import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.shaderc.Shaderc;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.lwjgl.system.MemoryUtil.NULL;

/**
 * GLSL-to-SPIR-V compiler backed by LWJGL shaderc.
 *
 * <p>Isolated from {@link VkComputeProgram} so production Cleanroom runtimes
 * that load precompiled {@code .spv} resources never link against
 * {@code org.lwjgl.util.shaderc.Shaderc}. Also serves as the build-time
 * precompiler entry point invoked by Gradle's {@code precompileSpirv} task
 * (q-superchunk-port-0313).
 */
public final class VkGlslCompiler {

    private VkGlslCompiler() {
    }

    /** Compiles GLSL compute source (entry point {@code main}) into a native-allocated SPIR-V buffer. */
    static ByteBuffer compileGlslToSpirv(String glslSource) {
        long compiler = Shaderc.shaderc_compiler_initialize();
        if (compiler == NULL) {
            throw new IllegalStateException("shaderc_compiler_initialize failed");
        }
        long options = Shaderc.shaderc_compile_options_initialize();
        try {
            Shaderc.shaderc_compile_options_set_source_language(
                    options, Shaderc.shaderc_source_language_glsl);
            Shaderc.shaderc_compile_options_set_target_env(
                    options, Shaderc.shaderc_target_env_vulkan, Shaderc.shaderc_env_version_vulkan_1_0);
            long result = Shaderc.shaderc_compile_into_spv(
                    compiler, glslSource, Shaderc.shaderc_glsl_compute_shader,
                    "superchunk.comp", "main", options);
            try {
                int status = Shaderc.shaderc_result_get_compilation_status(result);
                if (status != Shaderc.shaderc_compilation_status_success) {
                    throw new IllegalStateException("GLSL compile failed: "
                            + Shaderc.shaderc_result_get_error_message(result));
                }
                ByteBuffer bytes = Shaderc.shaderc_result_get_bytes(result);
                ByteBuffer copy = MemoryUtil.memAlloc(bytes.remaining());
                copy.put(bytes).flip();
                return copy;
            } finally {
                Shaderc.shaderc_result_release(result);
            }
        } finally {
            Shaderc.shaderc_compile_options_release(options);
            Shaderc.shaderc_compiler_release(compiler);
        }
    }

    /** Compiles GLSL compute source into a heap {@code byte[]} containing SPIR-V words. */
    static byte[] compileGlslToSpirvBytes(String glslSource) {
        ByteBuffer buf = compileGlslToSpirv(glslSource);
        try {
            byte[] out = new byte[buf.remaining()];
            buf.get(out);
            return out;
        } finally {
            MemoryUtil.memFree(buf);
        }
    }

    /**
     * Build-time precompiler entry point:
     * {@code java dev.superchunk.gpu.VkGlslCompiler <kernelsSourceDir> <spirvOutputDir>}
     */
    public static void main(String[] args) throws IOException {
        if (args.length != 2) {
            throw new IllegalArgumentException(
                    "Usage: VkGlslCompiler <kernelsSourceDir> <spirvOutputDir>");
        }
        Path srcDir = Paths.get(args[0]);
        Path outDir = Paths.get(args[1]);
        Files.createDirectories(outDir);

        String noise = Files.readString(srcDir.resolve("mc1122_noise.glsl"), StandardCharsets.UTF_8);

        compileAndWrite(
                noise + "\n" + Files.readString(
                        srcDir.resolve("mc1122_overworld_heightmap.glsl"), StandardCharsets.UTF_8),
                outDir.resolve("mc1122_overworld_heightmap.spv"));
        compileAndWrite(
                Files.readString(srcDir.resolve("mc1122_overworld_blocks.glsl"), StandardCharsets.UTF_8),
                outDir.resolve("mc1122_overworld_blocks.spv"));
        compileAndWrite(
                noise + "\n" + Files.readString(
                        srcDir.resolve("mc1122_nether_end_heightmap.glsl"), StandardCharsets.UTF_8),
                outDir.resolve("mc1122_nether_end_heightmap.spv"));
        compileAndWrite(
                Files.readString(srcDir.resolve("mc1122_nether_end_blocks.glsl"), StandardCharsets.UTF_8),
                outDir.resolve("mc1122_nether_end_blocks.spv"));
        compileAndWrite(
                Files.readString(srcDir.resolve("mc1122_minable_runs.glsl"), StandardCharsets.UTF_8),
                outDir.resolve("mc1122_minable_runs.spv"));
    }

    private static void compileAndWrite(String glslSource, Path target) throws IOException {
        byte[] spv = compileGlslToSpirvBytes(glslSource);
        Files.write(target, spv);
    }
}
