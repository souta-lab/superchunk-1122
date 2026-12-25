package dev.superchunk;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * q-superchunk-port-0553: the positive-control counters must count every
 * loadEntities call and every onLoad execution per route, split by
 * thread, and the k2capsummary line must carry the new keys so a leg can
 * show "exercised (total &gt; 0) and confined (off-thread == 0)" from
 * the summary alone. Counters are JVM-global, so all assertions use
 * deltas against a snapshot taken at test start.
 */
class K2PositiveControlTest {

    @Test
    void loadEntitiesCallsCountedOnAndOffThread() {
        long totalBefore = SuperChunkDiag.K2_LOADENT_TOTAL.get();
        long onBefore = SuperChunkDiag.K2_LOADENT_ONTHREAD.get();

        SuperChunkDiag.recordK2LoadEntitiesCall(true);
        SuperChunkDiag.recordK2LoadEntitiesCall(true);
        SuperChunkDiag.recordK2LoadEntitiesCall(false);

        assertEquals(totalBefore + 3, SuperChunkDiag.K2_LOADENT_TOTAL.get());
        assertEquals(onBefore + 2, SuperChunkDiag.K2_LOADENT_ONTHREAD.get());

        String line = SuperChunkDiag.k2capSummary();
        assertTrue(line.contains("loadEntTotal=" + (totalBefore + 3)), line);
        assertTrue(line.contains("loadEntOnThread=" + (onBefore + 2)), line);
    }

    @Test
    void onLoadRoutesCountedPerSiteAndThread() {
        int[] sites = {SuperChunkDiag.ONLOAD_REGISTER, SuperChunkDiag.ONLOAD_DORMANT,
                SuperChunkDiag.ONLOAD_SITEC, SuperChunkDiag.ONLOAD_FALLBACK};
        long[] totalBefore = new long[sites.length];
        long[] offBefore = new long[sites.length];
        for (int site : sites) {
            totalBefore[site] = SuperChunkDiag.onLoadTotal(site);
            offBefore[site] = SuperChunkDiag.onLoadOffThread(site);
        }

        for (int site : sites) {
            SuperChunkDiag.recordK2OnLoad(site, true);
            SuperChunkDiag.recordK2OnLoad(site, false);
        }

        for (int site : sites) {
            assertEquals(totalBefore[site] + 2, SuperChunkDiag.onLoadTotal(site));
            assertEquals(offBefore[site] + 1, SuperChunkDiag.onLoadOffThread(site));
        }

        String line = SuperChunkDiag.k2capSummary();
        assertTrue(line.contains("onLoadRegister=" + (totalBefore[SuperChunkDiag.ONLOAD_REGISTER] + 2)), line);
        assertTrue(line.contains("onLoadRegisterOff=" + (offBefore[SuperChunkDiag.ONLOAD_REGISTER] + 1)), line);
        assertTrue(line.contains("onLoadDormant=" + (totalBefore[SuperChunkDiag.ONLOAD_DORMANT] + 2)), line);
        assertTrue(line.contains("onLoadDormantOff=" + (offBefore[SuperChunkDiag.ONLOAD_DORMANT] + 1)), line);
        assertTrue(line.contains("onLoadSiteC=" + (totalBefore[SuperChunkDiag.ONLOAD_SITEC] + 2)), line);
        assertTrue(line.contains("onLoadSiteCOff=" + (offBefore[SuperChunkDiag.ONLOAD_SITEC] + 1)), line);
        assertTrue(line.contains("onLoadFallback=" + (totalBefore[SuperChunkDiag.ONLOAD_FALLBACK] + 2)), line);
        assertTrue(line.contains("onLoadFallbackOff=" + (offBefore[SuperChunkDiag.ONLOAD_FALLBACK] + 1)), line);
    }
}
