package dev.superchunk.chunkio;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Behavioral unit tests for the strict-mode shutdown drain fix
 * (q-superchunk-port-0583, addressing the q-0576 G1 bug where
 * save-wave budget exhaustion during shutdown left 27/4 chunks
 * skipped+dirty and unsaved on exit).
 */
class PopulatedSaveGuardShutdownTest {

    @AfterEach
    void resetLifecycleFlag() {
        PopulatedSaveGuardSupport.superchunk$markServerStopping(false);
    }

    @Test
    void multiPassShutdownDrainSavesAllSkippedChunksCleanlyWithFreshWaveBudgets() {
        List<String> initialSkipped = Arrays.asList("33,19", "33,18", "16,22", "32,22");
        Map<String, Boolean> dirty = new HashMap<>();
        for (String c : initialSkipped) {
            dirty.put(c, Boolean.TRUE);
        }

        // Simulate chunks finishing population across two retry passes:
        // pass 1 populates 33,19 and 33,18; pass 2 populates 16,22 and 32,22.
        AtomicInteger pass = new AtomicInteger();
        AtomicInteger budgetResets = new AtomicInteger();
        List<String> skippedInCurrentPass = new ArrayList<>();
        Set<String> persisted = new HashSet<>();
        AtomicLong clockNanos = new AtomicLong(1_000_000_000L);

        int forced = PopulatedSaveGuardSupport.drainSkippedLoop(
                initialSkipped,
                () -> {
                    List<String> out = new ArrayList<>(skippedInCurrentPass);
                    skippedInCurrentPass.clear();
                    return out;
                },
                chunk -> {
                    assertFalse(PopulatedSaveGuardSupport.isForceSaveBypassActive(),
                            "normal retry pass must not enable force-save bypass");
                    int currentPass = pass.get();
                    boolean populatedNow = (currentPass >= 1 && (chunk.equals("33,19") || chunk.equals("33,18")))
                            || (currentPass >= 2);
                    if (populatedNow) {
                        persisted.add(chunk);
                    } else {
                        skippedInCurrentPass.add(chunk);
                    }
                    // Advance synthetic clock by 1s per attempt (well within 120s cap).
                    clockNanos.addAndGet(1_000_000_000L);
                },
                dirty::put,
                () -> {
                    budgetResets.incrementAndGet();
                    pass.incrementAndGet();
                },
                clockNanos::get,
                120_000L);

        assertEquals(0, forced, "all chunks populated within drain budget -> zero force-saves");
        assertEquals(2, budgetResets.get(), "wave budget must be reset before each retry pass");
        assertEquals(new HashSet<>(initialSkipped), persisted,
                "every initially skipped chunk must be persisted before shutdown returns");
        for (String c : initialSkipped) {
            assertFalse(dirty.get(c), "persisted chunk " + c + " must be marked clean");
        }
        assertFalse(PopulatedSaveGuardSupport.isForceSaveBypassActive(),
                "force-save bypass must remain false after clean drain");
    }

    @Test
    void budgetExhaustionForceSavesRemainingChunksSoZeroChunksAreLost() {
        List<String> initialSkipped = Arrays.asList("33,1", "33,2", "33,3");
        Map<String, Boolean> dirty = new HashMap<>();
        for (String c : initialSkipped) {
            dirty.put(c, Boolean.TRUE);
        }

        // Simulate 33,1 populating on pass 1, while 33,2 and 33,3 stay wedged
        // until the shutdown drain budget expires.
        List<String> skippedInCurrentPass = new ArrayList<>();
        Set<String> persistedClean = new HashSet<>();
        Set<String> persistedForced = new HashSet<>();
        AtomicLong clockNanos = new AtomicLong(0L);
        AtomicInteger budgetResets = new AtomicInteger();

        int forced = PopulatedSaveGuardSupport.drainSkippedLoop(
                initialSkipped,
                () -> {
                    List<String> out = new ArrayList<>(skippedInCurrentPass);
                    skippedInCurrentPass.clear();
                    return out;
                },
                chunk -> {
                    if (PopulatedSaveGuardSupport.isForceSaveBypassActive()) {
                        persistedForced.add(chunk);
                        return;
                    }
                    if (chunk.equals("33,1")) {
                        persistedClean.add(chunk);
                    } else {
                        skippedInCurrentPass.add(chunk);
                    }
                    // Advance clock by 20s per retry attempt so 50s cap expires cleanly.
                    clockNanos.addAndGet(20_000_000_000L);
                },
                dirty::put,
                budgetResets::incrementAndGet,
                clockNanos::get,
                50_000L);

        assertEquals(2, forced, "exactly the 2 wedged chunks must fall back to force-save");
        assertTrue(budgetResets.get() >= 1, "at least one retry pass must run before force-save");
        assertEquals(Set.of("33,1"), persistedClean, "populated chunk must save cleanly without bypass");
        assertEquals(Set.of("33,2", "33,3"), persistedForced,
                "remaining unpopulated chunks must be force-saved under bypass instead of dropped");
        for (String c : initialSkipped) {
            assertFalse(dirty.get(c), "all chunks (clean + force-saved) must be marked clean");
        }
        assertFalse(PopulatedSaveGuardSupport.isForceSaveBypassActive(),
                "force-save bypass must be cleared in finally after fallback");
    }

    @Test
    void forceSaveBypassClearsEvenIfSaveThrows() {
        List<String> initialSkipped = List.of("10,22");
        AtomicLong clockNanos = new AtomicLong(0L);

        RuntimeException thrown = null;
        try {
            PopulatedSaveGuardSupport.drainSkippedLoop(
                    initialSkipped,
                    List::of,
                    chunk -> {
                        if (PopulatedSaveGuardSupport.isForceSaveBypassActive()) {
                            throw new IllegalStateException("simulated I/O failure");
                        }
                    },
                    (c, mod) -> {},
                    () -> {},
                    clockNanos::get,
                    0L); // 0ms budget -> immediate force-save path
        } catch (IllegalStateException e) {
            thrown = e;
        }

        assertTrue(thrown != null, "exception from saver must propagate");
        assertFalse(PopulatedSaveGuardSupport.isForceSaveBypassActive(),
                "ThreadLocal FORCE_SAVE_BYPASS must never leak after an exception");
    }

    @Test
    void serverStoppingLifecycleFlagTogglesCleanly() {
        assertFalse(PopulatedSaveGuardSupport.superchunk$isShuttingDown(null),
                "stopping flag starts false");
        PopulatedSaveGuardSupport.superchunk$markServerStopping(true);
        assertTrue(PopulatedSaveGuardSupport.superchunk$isShuttingDown(null),
                "stopping flag becomes true on FMLServerStoppingEvent");
        PopulatedSaveGuardSupport.superchunk$markServerStopping(false);
        assertFalse(PopulatedSaveGuardSupport.superchunk$isShuttingDown(null),
                "stopping flag resets false on FMLServerAboutToStartEvent (integrated server restart)");
    }
}
