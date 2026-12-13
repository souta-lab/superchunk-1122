package dev.superchunk;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * pop254 §6 contract for the parallel-populate blockers #1 and #4
 * (#5's close wiring is pinned here too):
 *
 * <ul>
 *   <li>#1 loadedChunks race: {@code ChunkProviderServerMixin} swaps the
 *       provider map for fastutil's synchronised wrapper at construction
 *       when populateParallel is on.</li>
 *   <li>#4 DecorationBiomes frame leak: the frame is bracketed by
 *       {@code ChunkDecorationFrameMixin}'s try/finally wrap, and the old
 *       HEAD/RETURN inject pair (which leaked on the throwing path) is
 *       gone from {@code ChunkGeneratorOverworldDecorationBiomesMixin}.</li>
 *   <li>#5 PopulatePool.close() wiring: {@code PopulatePoolRegistry}
 *       owns the close path and {@code SuperChunkMod} drives it on world
 *       unload / server stopping.</li>
 * </ul>
 *
 * Assertions run on raw class-file bytes (constant-pool substrings),
 * following {@code PulsarLayerContractTest}: mixin annotations are
 * CLASS-retention and invisible to reflection, and the bundled ASM
 * cannot parse the emitted class-file version.
 */
class PopulateGateContractTest {

    @Test
    void providerMixinSynchronizesLoadedChunks() throws IOException {
        String pool = classPool("dev.superchunk.mixin.server.ChunkProviderServerMixin");
        assertTrue(pool.contains("it/unimi/dsi/fastutil/longs/Long2ObjectMaps"),
                "ChunkProviderServerMixin must wrap loadedChunks with Long2ObjectMaps.synchronize (§6 #1)");
        assertTrue(pool.contains("superchunk$synchronizeLoadedChunks"),
                "ChunkProviderServerMixin must carry the <init> swap inject (§6 #1)");
    }

    @Test
    void populatePoolCloseIsWiredIntoLifecycle() throws IOException {
        // The registry (a plain class — mixin classes may not carry
        // public static helpers) owns the pools and their close path.
        String registryPool = classPool("dev.superchunk.scheduler.PopulatePoolRegistry");
        assertTrue(registryPool.contains("closeFor"),
                "PopulatePoolRegistry must expose the per-provider close (§6 #5)");
        assertTrue(registryPool.contains("closeAll"),
                "PopulatePoolRegistry must expose the close-all helper (§6 #5)");

        String mixinPool = classPool("dev.superchunk.mixin.server.ChunkProviderServerMixin");
        assertTrue(mixinPool.contains("dev/superchunk/scheduler/PopulatePoolRegistry"),
                "ChunkProviderServerMixin must take its populate pools from the registry (§6 #5)");

        String modPool = classPool("dev.superchunk.SuperChunkMod");
        assertTrue(modPool.contains("dev/superchunk/scheduler/PopulatePoolRegistry"),
                "SuperChunkMod must drive the registry close path from the lifecycle (§6 #5)");
        assertTrue(modPool.contains("closeFor"),
                "SuperChunkMod must close the world's pool on world unload (§6 #5)");
        assertTrue(modPool.contains("closeAll"),
                "SuperChunkMod must close all pools on server stopping (§6 #5)");
    }

    @Test
    void decorationFrameMixinIsRegisteredAndTargetsChunkPopulate() throws IOException {
        String json = new String(readClasspathBytes("/mixins.superchunk.json"), StandardCharsets.UTF_8);
        assertTrue(json.contains("\"worldgen.ChunkDecorationFrameMixin\""),
                "mixins.superchunk.json must register worldgen.ChunkDecorationFrameMixin (§6 #4)");

        String pool = classPool("dev.superchunk.mixin.worldgen.ChunkDecorationFrameMixin");
        assertTrue(pool.contains("func_186034_a"),
                "ChunkDecorationFrameMixin must target Chunk.populate(IChunkGenerator) by its SRG name (§6 #4)");
        assertTrue(pool.contains("func_185931_b"),
                "ChunkDecorationFrameMixin must wrap the IChunkGenerator.populate invoke by its SRG name (§6 #4)");
        assertTrue(pool.contains("dev/superchunk/worldgen/DecorationBiomes"),
                "ChunkDecorationFrameMixin must drive DecorationBiomes frames (§6 #4)");
    }

    @Test
    void oldLeakingBracketIsGone() throws IOException {
        String pool = classPool("dev.superchunk.mixin.worldgen.ChunkGeneratorOverworldDecorationBiomesMixin");
        assertFalse(pool.contains("superchunk$beginDecorationBiomes"),
                "the HEAD-inject frame open leaked on the throwing path and must stay removed (§6 #4)");
        assertFalse(pool.contains("superchunk$endDecorationBiomes"),
                "the RETURN-inject frame close leaked on the throwing path and must stay removed (§6 #4)");
    }

    private static String classPool(String className) throws IOException {
        byte[] bytes = readClasspathBytes("/" + className.replace('.', '/') + ".class");
        // ISO-8859-1 maps bytes 1:1 to chars, so ASCII constant-pool
        // UTF-8 entries stay searchable as substrings.
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }

    private static byte[] readClasspathBytes(String path) throws IOException {
        InputStream in = PopulateGateContractTest.class.getResourceAsStream(path);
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
