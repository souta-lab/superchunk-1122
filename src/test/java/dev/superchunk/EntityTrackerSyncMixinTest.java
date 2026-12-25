package dev.superchunk;

import dev.superchunk.server.SynchronizedIntHashMap;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Verifies the {@code server.EntityTrackerSyncMixin} priority contract against
 * StellarCore 1.6.11 and the concurrent track/untrack safety of the structures
 * it installs (q-superchunk-port-0526 seat, q-superchunk-port-0530 fix).
 */
class EntityTrackerSyncMixinTest {

    private static String mixinSource() throws Exception {
        return new String(
                Files.readAllBytes(Paths.get(
                        "src/main/java/dev/superchunk/mixin/server/EntityTrackerSyncMixin.java")),
                StandardCharsets.UTF_8);
    }

    @Test
    void mixinPriorityExceedsStellarCoreDefault() throws Exception {
        String src = mixinSource();
        // StellarCore 1.6.11 MixinEntityTracker uses the default priority 1000;
        // SuperChunk must apply strictly after it.
        assertTrue(src.contains("@Mixin(value = EntityTracker.class, priority = 2000)"),
                "EntityTrackerSyncMixin must declare priority 2000");
        assertTrue(src.contains("new SynchronizedIntHashMap"),
                "init handler must install the synchronized hash table");
        assertTrue(src.contains("ConcurrentHashMap.newKeySet()"),
                "init handler must install the concurrent entries set");
    }

    @Test
    void synchronizedHashTableSurvivesConcurrentTrackUntrack() throws Exception {
        final SynchronizedIntHashMap<Object> map = new SynchronizedIntHashMap<Object>();
        final int threads = 8;
        final int perThread = 5000;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicReference<Throwable> failure = new AtomicReference<Throwable>();

        for (int t = 0; t < threads; t++) {
            final int base = t * perThread;
            pool.submit(() -> {
                try {
                    start.await();
                    for (int i = 0; i < perThread; i++) {
                        int key = base + i;
                        Object value = new Object();
                        map.addKey(key, value);
                        if (map.lookup(key) != value) {
                            throw new AssertionError("lost entry for key " + key);
                        }
                        if ((i & 1) == 0) {
                            map.removeObject(key);
                        }
                    }
                } catch (Throwable e) {
                    failure.compareAndSet(null, e);
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        assertTrue(done.await(30, TimeUnit.SECONDS));
        pool.shutdownNow();
        if (failure.get() != null) {
            fail("concurrent track/untrack corrupted the hash table", failure.get());
        }
        // Odd-indexed entries of every thread must still be present and exact.
        for (int t = 0; t < threads; t++) {
            for (int i = 1; i < perThread; i += 2) {
                assertTrue(map.lookup(t * perThread + i) != null,
                        "missing surviving entry " + (t * perThread + i));
            }
            for (int i = 0; i < perThread; i += 2) {
                assertNull(map.lookup(t * perThread + i),
                        "removed entry still present " + (t * perThread + i));
            }
        }
    }

    @Test
    void concurrentEntriesSetIteratesWhileWorkersAdd() throws Exception {
        final Set<Integer> entries = ConcurrentHashMap.newKeySet();
        final int threads = 4;
        final int perThread = 2500;
        ExecutorService pool = Executors.newFixedThreadPool(threads + 1);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch addersDone = new CountDownLatch(threads);
        AtomicReference<Throwable> failure = new AtomicReference<Throwable>();

        // Iterator thread mimics EntityTracker.tick() iterating during adds.
        pool.submit(() -> {
            try {
                start.await();
                while (addersDone.getCount() > 0) {
                    for (Integer ignored : entries) {
                        // weakly consistent iteration must never throw
                    }
                }
            } catch (Throwable e) {
                failure.compareAndSet(null, e);
            }
        });
        for (int t = 0; t < threads; t++) {
            final int base = t * perThread;
            pool.submit(() -> {
                try {
                    start.await();
                    for (int i = 0; i < perThread; i++) {
                        entries.add(base + i);
                    }
                } catch (Throwable e) {
                    failure.compareAndSet(null, e);
                } finally {
                    addersDone.countDown();
                }
            });
        }
        start.countDown();
        assertTrue(addersDone.await(30, TimeUnit.SECONDS));
        pool.shutdownNow();
        if (failure.get() != null) {
            fail("concurrent add/iterate failed", failure.get());
        }
        assertEquals(threads * perThread, entries.size());
    }
}
