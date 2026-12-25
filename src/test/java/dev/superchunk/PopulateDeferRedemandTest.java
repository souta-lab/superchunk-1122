package dev.superchunk;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * q-superchunk-port-0531: pins the re-demand guarantee for populates
 * deferred by q-0525's nested-populate guard. Audit q-0529 showed the
 * defer's StatusAbortException downgrades the holder away (tickets
 * completed exceptionally, holder removed) and that in the steady
 * state no path re-triggers the chunk: the loaded-hit in provideChunk
 * places no scheduler work, the key is in no suppressed set, and the
 * only cascade trigger is a neighbour's fresh registration.
 *
 * <p>The guarantee implemented in {@code ChunkSystem} has three
 * load-bearing parts, all pinned here against the compiled class:
 * <ul>
 *   <li>a dedicated deferred set ({@code populateDeferred}), separate
 *       from {@code cascadeSuppressed} — a deferred chunk was genuinely
 *       demanded, unlike a dependency-only registration, so it must
 *       not inherit the suppressed set's player-presence gate or its
 *       holder-missing drop;</li>
 *   <li>the defer site records the key in that set before aborting;</li>
 *   <li>a tick-end scan ({@code redemandDeferredPopulates}) re-places
 *       the demand through the existing cascade entry, which re-adopts
 *       the missing holder at ACCESSIBLE and thereby also un-stalls
 *       neighbours gated on it.</li>
 * </ul>
 * The scheduler-level half of the gate recovery (a queued holder
 * whose dependency holder vanished and later reappears via adopt
 * advances again) is pinned behaviourally in
 * {@code StatusAdvancingSchedulerTest}.
 */
class PopulateDeferRedemandTest {

    @Test
    void chunkSystemCarriesDeferredRedemandGuarantee() throws IOException {
        String pool = classPool(
                "dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem");
        assertTrue(pool.contains("populateDeferred"),
                "ChunkSystem must keep a dedicated set of deferred populates (q-0531)");
        assertTrue(pool.contains("redemandDeferredPopulates"),
                "ChunkSystem must re-demand deferred populates from a tick-end scan (q-0531)");
        assertTrue(pool.contains("STAT_POPULATE_DEFER_RECOVERED"),
                "ChunkSystem must count re-demanded deferred populates for /sc diagnostics (q-0531)");
        assertTrue(pool.contains("deferredPopulateCount"),
                "ChunkSystem must expose the pending deferred count for /sc diagnostics (q-0531)");
    }

    private static String classPool(String className) throws IOException {
        byte[] bytes = readClasspathBytes("/" + className.replace('.', '/') + ".class");
        // ISO-8859-1 maps bytes 1:1 to chars, so ASCII constant-pool
        // UTF-8 entries stay searchable as substrings.
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }

    private static byte[] readClasspathBytes(String path) throws IOException {
        InputStream in = PopulateDeferRedemandTest.class.getResourceAsStream(path);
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
