package dev.superchunk.server;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that {@link SynchronizedIntHashMap} keeps vanilla
 * {@code IntHashMap} semantics for single-threaded callers and stays
 * structurally consistent under the parallel track/untrack-shaped access
 * that motivated it (q-superchunk-port-0326/0327).
 */
public class SynchronizedIntHashMapTest {

    @Test
    void basicOperationsMatchVanillaSemantics() {
        SynchronizedIntHashMap<String> map = new SynchronizedIntHashMap<>();
        assertNull(map.lookup(7));
        assertFalse(map.containsItem(7));
        map.addKey(7, "seven");
        assertTrue(map.containsItem(7));
        assertEquals("seven", map.lookup(7));
        map.addKey(7, "SEVEN");
        assertEquals("SEVEN", map.lookup(7));
        assertEquals("SEVEN", map.removeObject(7));
        assertFalse(map.containsItem(7));
        assertNull(map.lookup(7));
        map.addKey(1, "one");
        map.addKey(2, "two");
        map.clearMap();
        assertFalse(map.containsItem(1));
        assertFalse(map.containsItem(2));
    }

    @Test
    void concurrentDisjointKeyAccessLosesNothing() throws Exception {
        int threads = 8;
        int perThread = 4000;
        SynchronizedIntHashMap<Integer> map = new SynchronizedIntHashMap<>();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            final int base = t * perThread;
            futures.add(pool.submit(() -> {
                start.await();
                for (int i = 0; i < perThread; i++) {
                    map.addKey(base + i, base + i);
                }
                for (int i = 0; i < perThread; i++) {
                    Integer v = map.lookup(base + i);
                    if (v == null || v != base + i) {
                        throw new AssertionError("lost or wrong entry for key " + (base + i) + ": " + v);
                    }
                }
                for (int i = 0; i < perThread; i += 2) {
                    map.removeObject(base + i);
                }
                return null;
            }));
        }
        start.countDown();
        for (Future<?> f : futures) {
            f.get(120, TimeUnit.SECONDS);
        }
        pool.shutdownNow();
        for (int t = 0; t < threads; t++) {
            int base = t * perThread;
            for (int i = 0; i < perThread; i++) {
                if (i % 2 == 0) {
                    assertFalse(map.containsItem(base + i), "key " + (base + i) + " should be removed");
                } else {
                    assertEquals(base + i, map.lookup(base + i));
                }
            }
        }
    }
}
