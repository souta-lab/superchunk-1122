package dev.superchunk;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * q-superchunk-port-0540: the chunksystem state line built by
 * {@code ScCommand.describeChunkSystem()} is the only source of the
 * populate deferral counters ({@code deferrals=} /
 * {@code deferPending=} / {@code deferRecovered=}). In the q-0527
 * re-run 3 leg (sc-legfire-0537) it was returned to the command sender
 * only and never written to the server log, so the mandatory deferral
 * collation was unrecoverable from every log file. This test pins the
 * repair: the line is routed through
 * {@link SuperChunkDiag#logChunkSystemLine(String)} (the SuperChunk-Diag
 * logger, same as {@code k2capsummary}) from both {@code /sc diag} —
 * the command the leg driver actually issues — and {@code /sc
 * chunksystem}, and the helper returns the line unchanged so sender
 * feedback keeps working either way.
 */
class ScDiagChunkSystemLogTest {

    @Test
    void logChunkSystemLineReturnsLineUnchanged() {
        String line = "chunksystem active=true pending=0 holders=3 deferPending=0"
                + " deferRecovered=2 deferrals=5 demanded=10";
        assertEquals(line, SuperChunkDiag.logChunkSystemLine(line));
    }

    @Test
    void scCommandRoutesChunkSystemLineThroughDiagLogger() throws IOException {
        String diagPool = classPool("dev.superchunk.SuperChunkDiag");
        assertTrue(diagPool.contains("logChunkSystemLine"),
                "SuperChunkDiag must expose the chunksystem line logger (q-0540)");

        String commandPool = classPool("dev.superchunk.command.ScCommand");
        assertTrue(commandPool.contains("logChunkSystemLine"),
                "ScCommand must route the chunksystem state line through the diag logger (q-0540)");
        assertTrue(commandPool.contains("describeChunkSystem"),
                "ScCommand must still build the chunksystem state line (q-0540)");
    }

    private static String classPool(String className) throws IOException {
        byte[] bytes = readClasspathBytes("/" + className.replace('.', '/') + ".class");
        // ISO-8859-1 maps bytes 1:1 to chars, so ASCII constant-pool
        // UTF-8 entries stay searchable as substrings.
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }

    private static byte[] readClasspathBytes(String path) throws IOException {
        InputStream in = ScDiagChunkSystemLogTest.class.getResourceAsStream(path);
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
