package dev.superchunk;

import dev.superchunk.chunkio.PopulatedSaveGuardSupport;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * q-superchunk-port-0568 contract for the populated save guard ported
 * from the feat/sc-phase1a447-1220 lineage (unit B strict,
 * q-superchunk-port-0393; unit D 2x2, q-0397; unit D-prime 3x3,
 * q-0400; caller-side exclusion form, q-0433):
 *
 * <ul>
 *   <li>The decision logic lives in the plain class
 *       {@code PopulatedSaveGuardSupport} (mixin classes may not carry
 *       non-private statics, q-0437), with the anchor mixin registered
 *       but memberless.</li>
 *   <li>The skip is caller-side: a {@code @Redirect} on the
 *       {@code IChunkLoader.saveChunk} call inside
 *       {@code ChunkProviderServer.saveChunkData} — no cancellable
 *       inject and no {@code CallbackInfo.cancel()} anywhere in the
 *       guard (the q-0431 crash form).</li>
 *   <li>Strict form widens the cascade-source set to the full 3x3
 *       neighbourhood; the non-strict form guards only the chunk
 *       itself.</li>
 *   <li>Skipped chunks stay dirty: the decision records them and the
 *       {@code saveChunks} RETURN hook re-marks the drained set after
 *       vanilla clears the modified flag (PREREG-0432 §2-2-5 V1).</li>
 *   <li>{@code ChunkSystem} carries the populated queries the guard
 *       waits on ({@code isPopulated} / {@code awaitPopulated}).</li>
 * </ul>
 *
 * Assertions run on raw class-file bytes (constant-pool substrings),
 * following {@code PopulateGateContractTest}; the 3x3 offset table is
 * an {@code int[][]} literal with no constant-pool footprint, so that
 * one assertion reads the source file instead.
 */
class PopulatedSaveGuardContractTest {

    @Test
    void supportClassCarriesTheDecisionEntryPoints() throws IOException {
        String pool = classPool("dev.superchunk.chunkio.PopulatedSaveGuardSupport");
        assertTrue(pool.contains("superchunk$skipReason"),
                "PopulatedSaveGuardSupport must expose the caller-side decision (q-0433)");
        assertTrue(pool.contains("superchunk$drainSkippedChunks"),
                "PopulatedSaveGuardSupport must expose the skipped-dirty drain (V1)");
        assertTrue(pool.contains("superchunk$recordTraceIfEnabled"),
                "PopulatedSaveGuardSupport must keep the phase-trace hook point (q-0568 port note)");
        assertTrue(pool.contains("PopulatedSaveGuard(strict)"),
                "strict skips must be logged under the PopulatedSaveGuard(strict) marker");
        assertTrue(pool.contains("save-wave budget already spent"),
                "the shared save-wave budget exhaustion path must be present (q-0360)");
        assertTrue(pool.contains("superchunk$drainSkippedOnShutdown"),
                "PopulatedSaveGuardSupport must expose the shutdown drain loop (q-0583)");
        assertTrue(pool.contains("superchunk$isShuttingDown"),
                "PopulatedSaveGuardSupport must expose shutdown lifecycle detection (q-0583)");
        assertTrue(pool.contains("superchunk$markServerStopping"),
                "PopulatedSaveGuardSupport must expose server stopping lifecycle hook (q-0583)");
        assertFalse(pool.contains("CallbackInfo"),
                "the decision class must not use any cancellable-inject machinery (q-0431)");
    }

    @Test
    void strictSourceSetIsTheFull3x3Neighbourhood() throws IOException {
        String source = Files.readString(
                Paths.get("src/main/java/dev/superchunk/chunkio/PopulatedSaveGuardSupport.java"),
                StandardCharsets.UTF_8);
        assertTrue(source.contains("{{-1, -1}, {0, -1}, {1, -1}, {-1, 0}, {0, 0},"),
                "strict form must cover self + the four edge neighbours (unit D-prime),"
                        + " in PopulateOrder sequence (q-superchunk-port-0603)");
        assertTrue(source.contains("{1, 0}, {-1, 1}, {0, 1}, {1, 1}}"),
                "strict form must cover the four corner neighbours (unit D-prime 3x3)");
        assertTrue(source.contains(": new int[][]{{0, 0}};"),
                "non-strict form must guard only the chunk itself");
        assertFalse(source.contains("(d[0] == 0 && d[1] == 0)"),
                "self (0,0) must also use isNeighbourCascadeSettled so cascadeSuppressed frontier chunks do not force populate (q-0709 Seat A)");
    }

    @Test
    void callerSideHooksLiveInChunkProviderServerMixin() throws IOException {
        String pool = classPool("dev.superchunk.mixin.server.ChunkProviderServerMixin");
        assertTrue(pool.contains("superchunk$guardedSaveChunk"),
                "ChunkProviderServerMixin must carry the saveChunkData redirect handler (q-0433)");
        assertTrue(pool.contains("saveChunkData"),
                "the redirect must target saveChunkData, the only saveChunk caller (PREREG-0432 §2-2-3)");
        assertTrue(pool.contains("org/spongepowered/asm/mixin/injection/Redirect"),
                "the skip must be a @Redirect (no call made), never a cancel");
        assertTrue(pool.contains("superchunk$restoreSkippedDirty"),
                "ChunkProviderServerMixin must re-mark skipped chunks dirty at saveChunks RETURN (V1)");
        assertTrue(pool.contains("superchunk$drainSkippedOnShutdown"),
                "ChunkProviderServerMixin must drain skipped chunks on shutdown save (q-0583)");
        assertTrue(pool.contains("superchunk$drainAccessibleBeforeShutdownSave"),
                "ChunkProviderServerMixin must drain pending ACCESSIBLE registrations at saveChunks HEAD on shutdown (q-0709)");
        assertTrue(pool.contains("drainPendingAccessibleForShutdown"),
                "ChunkProviderServerMixin must delegate shutdown ACCESSIBLE drain to ChunkSystem (q-0709)");
        assertTrue(pool.contains("dev/superchunk/chunkio/PopulatedSaveGuardSupport"),
                "the hooks must delegate the decision to PopulatedSaveGuardSupport");
    }

    @Test
    void superChunkModWiresServerStoppingLifecycle() throws IOException {
        String pool = classPool("dev.superchunk.SuperChunkMod");
        assertTrue(pool.contains("superchunk$markServerStopping"),
                "SuperChunkMod must signal PopulatedSaveGuardSupport on server start/stop (q-0583)");
    }

    @Test
    void anchorMixinIsRegisteredAndTargetsAnvilChunkLoader() throws IOException {
        String json = new String(readClasspathBytes("/mixins.superchunk.json"), StandardCharsets.UTF_8);
        assertTrue(json.contains("\"chunkio.PopulatedSaveGuardMixin\""),
                "mixins.superchunk.json must register chunkio.PopulatedSaveGuardMixin");

        String pool = classPool("dev.superchunk.mixin.chunkio.PopulatedSaveGuardMixin");
        assertTrue(pool.contains("net/minecraft/world/chunk/storage/AnvilChunkLoader"),
                "the anchor mixin must target AnvilChunkLoader, as on the originating branch");
    }

    @Test
    void chunkSystemCarriesThePopulatedQueries() throws IOException {
        String pool = classPool(
                "dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem");
        assertTrue(pool.contains("isPopulated"),
                "ChunkSystem must expose the neighbourhood populated query (unit D)");
        assertTrue(pool.contains("isNeighbourCascadeSettled"),
                "ChunkSystem must expose cascade-suppressed neighbour settlement query (q-0591)");
        assertTrue(pool.contains("awaitPopulated"),
                "ChunkSystem must expose the bounded populated wait (q-0357)");
        assertTrue(pool.contains("submitPopulateSingle"),
                "ChunkSystem.awaitPopulated must demand single-chunk populate without 3x3 crawl (q-0591)");
        assertTrue(pool.contains("drainPendingAccessibleForShutdown"),
                "ChunkSystem must expose shutdown ACCESSIBLE registration drain (q-0709)");
    }

    @Test
    void skippedDirtyDrainStartsEmptyAndStaysEmpty() {
        // The drain is the leak guard for the V1 dirty registry: with
        // nothing skipped it must return an empty list, and draining
        // must clear (a second drain is empty too).
        assertTrue(PopulatedSaveGuardSupport.superchunk$drainSkippedChunks().isEmpty(),
                "drain with no skips must be empty");
        assertTrue(PopulatedSaveGuardSupport.superchunk$drainSkippedChunks().isEmpty(),
                "drain must clear the registry (no residue accumulates)");
    }

    private static String classPool(String className) throws IOException {
        byte[] bytes = readClasspathBytes("/" + className.replace('.', '/') + ".class");
        // ISO-8859-1 maps bytes 1:1 to chars, so ASCII constant-pool
        // UTF-8 entries stay searchable as substrings.
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }

    private static byte[] readClasspathBytes(String path) throws IOException {
        InputStream in = PopulatedSaveGuardContractTest.class.getResourceAsStream(path);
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
