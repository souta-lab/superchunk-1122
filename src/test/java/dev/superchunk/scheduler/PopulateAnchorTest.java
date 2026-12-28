package dev.superchunk.scheduler;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Single-anchor confinement contract (q-superchunk-port-0449): the
 * anchor block of a chunk is exactly the 2x2 forward block, same-colour
 * FOUR anchor blocks are pairwise disjoint (the FOUR unlock condition),
 * the thread-local anchor nests/restores, and the held wave form of
 * PopulatePool does not re-execute an unsettled key across wave runs.
 */
class PopulateAnchorTest {

    private static long key(int x, int z) {
        return ((long) z << 32) | (x & 0xffffffffL);
    }

    @Test
    void anchorBlockIsExactlyTheForward2x2() {
        List<Long> block = ColorWaveScheduler.anchorBlockKeys(3, -2);
        assertEquals(4, block.size());
        assertTrue(block.contains(key(3, -2)));
        assertTrue(block.contains(key(4, -2)));
        assertTrue(block.contains(key(3, -1)));
        assertTrue(block.contains(key(4, -1)));
        assertTrue(ColorWaveScheduler.withinAnchor(3, -2, 4, -1));
        assertFalse(ColorWaveScheduler.withinAnchor(3, -2, 2, -2), "-x writes are never confined");
        assertFalse(ColorWaveScheduler.withinAnchor(3, -2, 3, -3), "-z writes are never confined");
        assertFalse(ColorWaveScheduler.withinAnchor(3, -2, 5, -2));
    }

    @Test
    void sameColorFourAnchorBlocksAreDisjoint() {
        // The FOUR unlock condition: for any two distinct chunks of the
        // same FOUR colour, their single-anchor 2x2 write blocks share
        // no chunk — so anchor-confined populates of one colour can run
        // in parallel without write races.
        for (int x1 = -6; x1 < 6; x1++) {
            for (int z1 = -6; z1 < 6; z1++) {
                for (int x2 = -6; x2 < 6; x2++) {
                    for (int z2 = -6; z2 < 6; z2++) {
                        if (x1 == x2 && z1 == z2) {
                            continue;
                        }
                        if (ColorWaveScheduler.colorOf(x1, z1, ColorWaveScheduler.Mode.FOUR)
                                != ColorWaveScheduler.colorOf(x2, z2, ColorWaveScheduler.Mode.FOUR)) {
                            continue;
                        }
                        Set<Long> a = new HashSet<>(ColorWaveScheduler.anchorBlockKeys(x1, z1));
                        Set<Long> b = new HashSet<>(ColorWaveScheduler.anchorBlockKeys(x2, z2));
                        a.retainAll(b);
                        assertTrue(a.isEmpty(),
                                "FOUR anchor overlap " + x1 + "," + z1 + " vs " + x2 + "," + z2);
                    }
                }
            }
        }
    }

    @Test
    void anchorPushPopNestsAndRestores() {
        assertFalse(PopulateAnchor.isActive());
        assertTrue(PopulateAnchor.confines(99, 99), "no anchor -> nothing to confine against");
        int[] outer = PopulateAnchor.push(10, 20);
        try {
            assertTrue(PopulateAnchor.isActive());
            assertTrue(PopulateAnchor.confines(11, 21));
            assertFalse(PopulateAnchor.confines(9, 20));
            int[] inner = PopulateAnchor.push(0, 0);
            try {
                assertEquals(0, PopulateAnchor.anchorX());
                assertTrue(PopulateAnchor.confines(1, 1));
                assertFalse(PopulateAnchor.confines(10, 20));
            } finally {
                PopulateAnchor.pop(inner);
            }
            assertEquals(10, PopulateAnchor.anchorX());
            assertEquals(20, PopulateAnchor.anchorZ());
        } finally {
            PopulateAnchor.pop(outer);
        }
        assertFalse(PopulateAnchor.isActive());
    }

    @Test
    void heldWaveDoesNotReexecuteUnsettledKeyAcrossWaveRuns() throws Exception {
        try (PopulatePool pool = new PopulatePool(2)) {
            AtomicInteger runs = new AtomicInteger();
            AtomicBoolean released = new AtomicBoolean();
            Map<Long, PopulatePool.PopulateTask> tasks = new java.util.LinkedHashMap<>();
            List<Long> keys = new ArrayList<>();
            for (int x = 0; x < 3; x++) {
                for (int z = 0; z < 3; z++) {
                    long k = key(x, z);
                    keys.add(k);
                    tasks.put(k, runs::incrementAndGet);
                }
            }
            pool.runWaveOrderedHeld(tasks, ColorWaveScheduler.Mode.NINE, k -> released::get);
            assertEquals(keys.size(), runs.get());
            // A later RETURN scan re-offers the same unsettled keys:
            // held entries coalesce, nothing re-executes.
            pool.runWaveOrderedHeld(tasks, ColorWaveScheduler.Mode.NINE, k -> released::get);
            assertEquals(keys.size(), runs.get());
            released.set(true);
            pool.runWaveOrderedHeld(tasks, ColorWaveScheduler.Mode.NINE, k -> released::get);
            assertEquals(keys.size() * 2, runs.get());
        }
    }
}
