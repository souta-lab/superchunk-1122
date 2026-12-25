package dev.superchunk;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * q-superchunk-port-0521: the k2capsummary line must always carry all four
 * K2 counters (including the total, which the capped per-event lines cannot
 * reconstruct), so a zero-hit leg can still recover exact values.
 */
class K2CaptureSummaryTest {

    @Test
    void summaryCarriesAllFourCounters() {
        long totalBefore = SuperChunkDiag.K2_DUPREMOVE_TOTAL.get();
        // Server-thread removal: counts toward the total only.
        SuperChunkDiag.recordK2RemoveEntityDangerously(false, java.util.UUID.randomUUID());
        String line = SuperChunkDiag.k2capSummary();
        assertTrue(line.startsWith("k2capsummary "), line);
        assertTrue(line.contains("loadEntOffThread=" + SuperChunkDiag.K2_LOADENT_OFFTHREAD.get()), line);
        assertTrue(line.contains("dupRemoveTotal=" + (totalBefore + 1)), line);
        assertTrue(line.contains("dupRemoveOffThread=" + SuperChunkDiag.K2_DUPREMOVE_OFFTHREAD.get()), line);
        assertTrue(line.contains("dupRemoveViaLoadEntOffThread="
                + SuperChunkDiag.K2_DUPREMOVE_VIA_LOADENT_OFFTHREAD.get()), line);
    }
}
