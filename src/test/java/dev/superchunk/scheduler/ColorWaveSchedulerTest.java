package dev.superchunk.scheduler;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Colour-wave contract (q-superchunk-port-0447): colour assignment is a
 * pure function of chunk coordinates, same-colour write sets are disjoint
 * for the mode's populate shape, and PopulatePool.runWaveOrdered never
 * lets a later wave start before the previous wave has fully finished,
 * regardless of the order tasks were offered in.
 */
class ColorWaveSchedulerTest {

    private static long key(int x, int z) {
        return ((long) z << 32) | (x & 0xffffffffL);
    }

    @Test
    void colorsCoverAllResiduesAndRepeatWithPeriod() {
        for (ColorWaveScheduler.Mode mode : ColorWaveScheduler.Mode.values()) {
            boolean[] seen = new boolean[mode.colorCount()];
            int p = mode.period();
            for (int x = -2 * p; x < 2 * p; x++) {
                for (int z = -2 * p; z < 2 * p; z++) {
                    int c = ColorWaveScheduler.colorOf(x, z, mode);
                    seen[c] = true;
                    assertEquals(c, ColorWaveScheduler.colorOf(x + p, z, mode));
                    assertEquals(c, ColorWaveScheduler.colorOf(x, z + p, mode));
                    assertEquals(c, ColorWaveScheduler.colorOfKey(key(x, z), mode));
                }
            }
            for (boolean s : seen) {
                assertTrue(s);
            }
        }
    }

    @Test
    void sameColorChunksAreDisjointForTheModeWriteShape() {
        // NINE: legacy populate writes the chunk +/-1 on each axis, so
        // same-colour chunks must be >=3 apart on both axes when equal
        // on one axis... precisely: not both |dx|<=2 and |dz|<=2 unless equal.
        for (int x1 = -6; x1 < 6; x1++) {
            for (int z1 = -6; z1 < 6; z1++) {
                for (int x2 = -6; x2 < 6; x2++) {
                    for (int z2 = -6; z2 < 6; z2++) {
                        if (x1 == x2 && z1 == z2) {
                            continue;
                        }
                        if (ColorWaveScheduler.colorOf(x1, z1, ColorWaveScheduler.Mode.NINE)
                                == ColorWaveScheduler.colorOf(x2, z2, ColorWaveScheduler.Mode.NINE)) {
                            assertTrue(Math.abs(x1 - x2) >= 3 || Math.abs(z1 - z2) >= 3,
                                    "NINE overlap " + x1 + "," + z1 + " vs " + x2 + "," + z2);
                        }
                        if (ColorWaveScheduler.colorOf(x1, z1, ColorWaveScheduler.Mode.FOUR)
                                == ColorWaveScheduler.colorOf(x2, z2, ColorWaveScheduler.Mode.FOUR)) {
                            // Single-anchor 2x2 blocks [x,x+1]x[z,z+1] disjoint:
                            // never (x2 in [x1-1,x1+1] and z2 in [z1-1,z1+1]).
                            assertTrue(Math.abs(x1 - x2) >= 2 || Math.abs(z1 - z2) >= 2,
                                    "FOUR overlap " + x1 + "," + z1 + " vs " + x2 + "," + z2);
                        }
                    }
                }
            }
        }
    }

    @Test
    void wavesRunInColorOrderRegardlessOfOfferOrder() throws Exception {
        Map<Long, PopulatePool.PopulateTask> tasks = new LinkedHashMap<>();
        List<String> events = new CopyOnWriteArrayList<>();
        Map<Long, Integer> colorByKey = new ConcurrentHashMap<>();
        // A 6x6 area covers all 9 NINE colours; offer in reverse key order.
        List<Long> keys = new ArrayList<>();
        for (int x = 0; x < 6; x++) {
            for (int z = 0; z < 6; z++) {
                keys.add(key(x, z));
            }
        }
        Collections.reverse(keys);
        for (Long k : keys) {
            int color = ColorWaveScheduler.colorOfKey(k, ColorWaveScheduler.Mode.NINE);
            colorByKey.put(k, color);
            tasks.put(k, () -> {
                events.add("start:" + color + ":" + k);
                Thread.sleep(1);
                events.add("end:" + color + ":" + k);
            });
        }
        try (PopulatePool pool = new PopulatePool(4)) {
            pool.runWaveOrdered(tasks, ColorWaveScheduler.Mode.NINE);
        }
        // Every "end" of colour c precedes every "start" of colour c+1.
        Map<Integer, Integer> firstStart = new ConcurrentHashMap<>();
        Map<Integer, Integer> lastEnd = new ConcurrentHashMap<>();
        for (int i = 0; i < events.size(); i++) {
            String e = events.get(i);
            int color = Integer.parseInt(e.split(":")[1]);
            if (e.startsWith("start")) {
                firstStart.putIfAbsent(color, i);
            } else {
                lastEnd.put(color, i);
            }
        }
        for (int c = 0; c + 1 < ColorWaveScheduler.Mode.NINE.colorCount(); c++) {
            if (firstStart.containsKey(c + 1)) {
                assertTrue(lastEnd.get(c) < firstStart.get(c + 1),
                        "wave " + (c + 1) + " started before wave " + c + " finished");
            }
        }
        assertEquals(keys.size() * 2, events.size());
    }

    @Test
    void waveFailureDoesNotSkipLaterWaves() throws Exception {
        Map<Long, PopulatePool.PopulateTask> tasks = new LinkedHashMap<>();
        List<Long> ran = new CopyOnWriteArrayList<>();
        for (int x = 0; x < 3; x++) {
            for (int z = 0; z < 3; z++) {
                long k = key(x, z);
                tasks.put(k, () -> {
                    ran.add(k);
                    if (k == key(0, 0)) {
                        throw new IllegalStateException("boom");
                    }
                });
            }
        }
        try (PopulatePool pool = new PopulatePool(2)) {
            try {
                pool.runWaveOrdered(tasks, ColorWaveScheduler.Mode.NINE);
                throw new AssertionError("failure must propagate");
            } catch (IllegalStateException expected) {
                // expected: first failure rethrown after all waves ran
            }
        }
        assertEquals(tasks.size(), ran.size());
    }
}
