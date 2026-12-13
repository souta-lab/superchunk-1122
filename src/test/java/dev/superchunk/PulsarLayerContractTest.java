package dev.superchunk;

import net.minecraft.init.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * q-0262 contract: Pulsar is the required foundation lighting engine and
 * SuperChunk layers on top of it, so {@code ChunkFastBuilderMixin} only
 * stands down for a rival lighting engine (Alfheim / Phosphor / Hesperus),
 * never for Pulsar alone. Also pins the {@code lithium.BlockLightHookMixin}
 * registration in {@code mixins.superchunk.json}.
 */
class PulsarLayerContractTest {

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    // --- shouldStandDownChunkFastBuilder truth table -----------------------
    // Contract: true only when a rival lighting engine is present.

    @Test
    void neitherPulsarNorRivalKeepsChunkFastBuilder() {
        assertFalse(SuperChunkMixinPlugin.shouldStandDownChunkFastBuilder(false, false));
    }

    @Test
    void pulsarAloneKeepsChunkFastBuilder() {
        // Pulsar is the required foundation; SuperChunk layers on top of it.
        assertFalse(SuperChunkMixinPlugin.shouldStandDownChunkFastBuilder(true, false));
    }

    @Test
    void rivalAloneStandsDownChunkFastBuilder() {
        assertTrue(SuperChunkMixinPlugin.shouldStandDownChunkFastBuilder(false, true));
    }

    @Test
    void rivalWinsWhenBothPresent() {
        assertTrue(SuperChunkMixinPlugin.shouldStandDownChunkFastBuilder(true, true));
    }

    // --- mixins.superchunk.json registration -------------------------------

    @Test
    void mixinConfigRegistersBlockLightHookAndChunkFastBuilder() throws IOException {
        String json = readClasspathResource("/mixins.superchunk.json");
        String mixinsArray = extractMixinsArray(json);
        assertTrue(mixinsArray.contains("\"lithium.BlockLightHookMixin\""),
                "mixins.superchunk.json \"mixins\" must register lithium.BlockLightHookMixin");
        assertTrue(mixinsArray.contains("\"worldgen.ChunkFastBuilderMixin\""),
                "mixins.superchunk.json \"mixins\" must keep worldgen.ChunkFastBuilderMixin");
    }

    // --- BlockLightHookMixin target ----------------------------------------
    // @Mixin (org.spongepowered.asm.mixin.Mixin) is retained with
    // RetentionPolicy.CLASS, so it is invisible to reflection
    // (Class#getAnnotation returns null). Verified instead on the raw
    // class-file bytes: the constant pool must name the @Mixin target
    // (net/minecraft/block/Block) and both position-aware hook
    // descriptors the mixin injects into. (An ASM ClassReader pass was
    // tried first and rejected: the ASM bundled in this environment
    // cannot parse the class-file version the build emits.)

    @Test
    void blockLightHookMixinTargetsBlock() throws IOException {
        String className = "dev.superchunk.mixin.lithium.BlockLightHookMixin";
        Class<?> clazz;
        try {
            clazz = Class.forName(className, false, getClass().getClassLoader());
        } catch (ClassNotFoundException e) {
            fail("BlockLightHookMixin must exist on the classpath: " + e.getMessage());
            return;
        }
        assertNotNull(clazz);

        byte[] classBytes = readClasspathBytes(
                "/" + className.replace('.', '/') + ".class");
        // ISO-8859-1 maps bytes 1:1 to chars, so the ASCII constant-pool
        // UTF-8 entries stay searchable as substrings.
        String pool = new String(classBytes, StandardCharsets.ISO_8859_1);
        assertTrue(pool.contains("net/minecraft/block/Block"),
                "BlockLightHookMixin @Mixin must target net.minecraft.block.Block");
        assertTrue(pool.contains("getLightOpacity(Lnet/minecraft/block/state/IBlockState;"),
                "BlockLightHookMixin must inject into the position-aware getLightOpacity");
        assertTrue(pool.contains("getLightValue(Lnet/minecraft/block/state/IBlockState;"),
                "BlockLightHookMixin must inject into the position-aware getLightValue");
    }

    /** Substring between the brackets of the top-level "mixins" array. */
    private static String extractMixinsArray(String json) {
        int key = json.indexOf("\"mixins\"");
        assertTrue(key >= 0, "mixins.superchunk.json has no \"mixins\" key");
        int open = json.indexOf('[', key);
        int close = open >= 0 ? json.indexOf(']', open) : -1;
        assertTrue(open >= 0 && close > open, "\"mixins\" array is not well-formed");
        return json.substring(open, close + 1);
    }

    private static String readClasspathResource(String path) throws IOException {
        return new String(readClasspathBytes(path), StandardCharsets.UTF_8);
    }

    private static byte[] readClasspathBytes(String path) throws IOException {
        InputStream in = PulsarLayerContractTest.class.getResourceAsStream(path);
        assertNotNull(in, "classpath resource not found: " + path);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }
}
