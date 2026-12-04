package dev.superchunk.scheduler;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class TerrainPrefetchPoolTest {

    private static void awaitCached(TerrainPrefetchPool<?> pool, int x, int z) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!pool.isInFlightOrCached(x, z) || pool.cachedCount() == 0) {
            if (System.nanoTime() > deadline) {
                fail("prefetch did not finish for " + x + "," + z);
            }
            Thread.sleep(5);
        }
    }

    @Test
    void ringOffsetsAreNearestFirstAndComplete() {
        List<int[]> ring = TerrainPrefetchPool.ringOffsets(1);
        assertEquals(9, ring.size());
        assertArrayEquals(new int[]{0, 0}, ring.get(0));
        assertEquals(25, TerrainPrefetchPool.ringOffsets(2).size());
        assertEquals(1, TerrainPrefetchPool.ringOffsets(0).size());
        int prev = -1;
        for (int[] o : ring) {
            int d = o[0] * o[0] + o[1] * o[1];
            assertTrue(d >= prev);
            prev = d;
        }
    }

    @Test
    void keyMatchesChunkPosAsLongLayout() {
        assertEquals(0L, TerrainPrefetchPool.key(0, 0));
        assertEquals(1L, TerrainPrefetchPool.key(1, 0));
        assertEquals(1L << 32, TerrainPrefetchPool.key(0, 1));
        assertEquals(-1L, TerrainPrefetchPool.key(-1, -1));
    }

    @Test
    void prefetchGeneratesOnceAndPollConsumes() throws Exception {
        AtomicInteger generations = new AtomicInteger();
        try (TerrainPrefetchPool<String> pool = new TerrainPrefetchPool<>(2, 16, (x, z) -> {
            generations.incrementAndGet();
            return "chunk-" + x + "," + z;
        })) {
            pool.prefetch(10, 10, 0, null);
            pool.prefetch(10, 10, 0, null); // duplicate request must not regenerate
            awaitCached(pool, 10, 10);
            Optional<String> chunk = pool.poll(10, 10);
            assertTrue(chunk.isPresent());
            assertEquals("chunk-10,10", chunk.get());
            assertEquals(1, generations.get());
            assertTrue(pool.poll(10, 10).isEmpty()); // consumed exactly once
            assertEquals(1, pool.hits());
        }
    }

    @Test
    void knownPredicateSkipsGeneration() throws Exception {
        AtomicInteger generations = new AtomicInteger();
        try (TerrainPrefetchPool<String> pool = new TerrainPrefetchPool<>(2, 64, (x, z) -> {
            generations.incrementAndGet();
            return "c";
        })) {
            Set<Long> known = ConcurrentHashMap.newKeySet();
            known.add(TerrainPrefetchPool.key(0, 0));
            pool.prefetch(0, 0, 1, known::contains);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (pool.generated() < 8 && System.nanoTime() < deadline) {
                Thread.sleep(5);
            }
            assertEquals(8, pool.generated()); // 3x3 ring minus the known centre
            assertEquals(8, generations.get());
        }
    }

    @Test
    void cacheEvictsEldestBeyondCapacity() throws Exception {
        CountDownLatch gate = new CountDownLatch(1);
        try (TerrainPrefetchPool<Integer> pool = new TerrainPrefetchPool<>(1, 2, (x, z) -> {
            gate.await();
            return x;
        })) {
            pool.prefetch(0, 0, 0, null);
            pool.prefetch(5, 0, 0, null);
            pool.prefetch(9, 0, 0, null);
            gate.countDown();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (pool.generated() < 3 && System.nanoTime() < deadline) {
                Thread.sleep(5);
            }
            assertEquals(3, pool.generated());
            assertEquals(2, pool.cachedCount());
            assertTrue(pool.evicted() >= 1);
            assertTrue(pool.poll(0, 0).isEmpty()); // eldest was evicted
            assertTrue(pool.poll(9, 0).isPresent());
        }
    }

    @Test
    void generatorFailureIsCountedAndDoesNotPoisonPool() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        try (TerrainPrefetchPool<String> pool = new TerrainPrefetchPool<>(1, 8, (x, z) -> {
            if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("boom");
            }
            return "ok";
        })) {
            pool.prefetch(0, 0, 0, null);
            pool.prefetch(3, 3, 0, null);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while ((pool.generated() < 1 || pool.failures() < 1) && System.nanoTime() < deadline) {
                Thread.sleep(5);
            }
            assertEquals(1, pool.failures());
            assertEquals(1, pool.generated());
            assertEquals("ok", pool.poll(3, 3).orElseThrow());
        }
    }
}
