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
        // Cached per radius (q-0084): same instance, unmodifiable.
        assertSame(ring, TerrainPrefetchPool.ringOffsets(1));
        assertThrows(UnsupportedOperationException.class, () -> ring.add(new int[]{9, 9}));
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
    void batchPrefetchSubmitsWholeRingAsOneTask() throws Exception {
        AtomicInteger batchCalls = new AtomicInteger();
        AtomicInteger batchPositions = new AtomicInteger();
        AtomicInteger singleCalls = new AtomicInteger();
        TerrainPrefetchPool.BatchGenerator<String> batch = positions -> {
            batchCalls.incrementAndGet();
            batchPositions.addAndGet(positions.size());
            java.util.Map<Long, String> out = new java.util.HashMap<>();
            for (int[] p : positions) {
                out.put(TerrainPrefetchPool.key(p[0], p[1]), "chunk-" + p[0] + "," + p[1]);
            }
            return out;
        };
        try (TerrainPrefetchPool<String> pool = new TerrainPrefetchPool<>(2, 64,
                (x, z) -> {
                    singleCalls.incrementAndGet();
                    return "single";
                }, batch)) {
            pool.prefetch(0, 0, 1, null); // 3x3 ring = 9 fresh positions
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (pool.generated() < 9 && System.nanoTime() < deadline) {
                Thread.sleep(5);
            }
            assertEquals(9, pool.generated());
            assertEquals(1, batchCalls.get()); // one task for the whole list
            assertEquals(9, batchPositions.get());
            assertEquals(0, singleCalls.get()); // per-position generator untouched
            assertEquals(9, pool.cachedCount());
            assertEquals("chunk-1,-1", pool.poll(1, -1).orElseThrow());
        }
    }

    @Test
    void singleFreshPositionFallsBackToPerPositionPath() throws Exception {
        AtomicInteger batchCalls = new AtomicInteger();
        AtomicInteger singleCalls = new AtomicInteger();
        TerrainPrefetchPool.BatchGenerator<String> batch = positions -> {
            batchCalls.incrementAndGet();
            return java.util.Map.of();
        };
        try (TerrainPrefetchPool<String> pool = new TerrainPrefetchPool<>(2, 16,
                (x, z) -> {
                    singleCalls.incrementAndGet();
                    return "single-" + x + "," + z;
                }, batch)) {
            pool.prefetch(4, 4, 0, null); // radius 0 = exactly one fresh position
            awaitCached(pool, 4, 4);
            assertEquals(0, batchCalls.get());
            assertEquals(1, singleCalls.get());
            assertEquals("single-4,4", pool.poll(4, 4).orElseThrow());
        }
    }

    @Test
    void batchPartialResultLeavesMissingPositionsReschedulable() throws Exception {
        TerrainPrefetchPool.BatchGenerator<String> batch = positions -> {
            java.util.Map<Long, String> out = new java.util.HashMap<>();
            for (int[] p : positions) {
                if (p[0] == 0 && p[1] == 0) {
                    continue; // centre missing from the batch result
                }
                out.put(TerrainPrefetchPool.key(p[0], p[1]), "chunk-" + p[0] + "," + p[1]);
            }
            return out;
        };
        try (TerrainPrefetchPool<String> pool = new TerrainPrefetchPool<>(2, 64,
                (x, z) -> "single-" + x + "," + z, batch)) {
            pool.prefetch(0, 0, 1, null);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (pool.generated() < 8 && System.nanoTime() < deadline) {
                Thread.sleep(5);
            }
            assertEquals(8, pool.generated());
            assertEquals(8, pool.cachedCount());
            assertEquals(0, pool.failures()); // a missing entry is not a failure
            assertFalse(pool.isInFlightOrCached(0, 0)); // free to be rescheduled
            // Reschedule: the centre is now the only fresh position, so it goes
            // through the per-position path and lands in the cache.
            // awaitCached cannot be used here: its condition is satisfied as
            // soon as the centre is merely in flight because cachedCount()
            // already counts the 8 batch neighbours, so poll() would race the
            // asynchronous per-position generation. Poll until it lands.
            pool.prefetch(0, 0, 0, null);
            Optional<String> centre = Optional.empty();
            deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (centre.isEmpty() && System.nanoTime() < deadline) {
                centre = pool.poll(0, 0);
                if (centre.isEmpty()) {
                    Thread.sleep(5);
                }
            }
            assertEquals("single-0,0", centre.orElseThrow());
        }
    }

    @Test
    void batchFailureCountsPerPositionAndDoesNotPoisonPool() throws Exception {
        AtomicInteger batchCalls = new AtomicInteger();
        TerrainPrefetchPool.BatchGenerator<String> batch = positions -> {
            if (batchCalls.incrementAndGet() == 1) {
                throw new IllegalStateException("batch boom");
            }
            java.util.Map<Long, String> out = new java.util.HashMap<>();
            for (int[] p : positions) {
                out.put(TerrainPrefetchPool.key(p[0], p[1]), "chunk-" + p[0] + "," + p[1]);
            }
            return out;
        };
        try (TerrainPrefetchPool<String> pool = new TerrainPrefetchPool<>(2, 64,
                (x, z) -> "single", batch)) {
            pool.prefetch(0, 0, 1, null);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (pool.failures() < 9 && System.nanoTime() < deadline) {
                Thread.sleep(5);
            }
            assertEquals(9, pool.failures()); // one failure per batch position
            assertEquals(0, pool.generated());
            assertEquals(0, pool.cachedCount());
            assertFalse(pool.isInFlightOrCached(0, 0));
            pool.prefetch(0, 0, 1, null); // retry reaches the batch generator again
            deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (pool.generated() < 9 && System.nanoTime() < deadline) {
                Thread.sleep(5);
            }
            assertEquals(9, pool.generated());
            assertEquals(2, batchCalls.get());
        }
    }

    @Test
    void invalidateDuringBatchDropsOnlyThatPosition() throws Exception {
        CountDownLatch batchStarted = new CountDownLatch(1);
        CountDownLatch releaseBatch = new CountDownLatch(1);
        TerrainPrefetchPool.BatchGenerator<String> batch = positions -> {
            batchStarted.countDown();
            releaseBatch.await();
            java.util.Map<Long, String> out = new java.util.HashMap<>();
            for (int[] p : positions) {
                out.put(TerrainPrefetchPool.key(p[0], p[1]), "chunk-" + p[0] + "," + p[1]);
            }
            return out;
        };
        try (TerrainPrefetchPool<String> pool = new TerrainPrefetchPool<>(2, 64,
                (x, z) -> "single", batch)) {
            pool.prefetch(0, 0, 1, null);
            assertTrue(batchStarted.await(10, TimeUnit.SECONDS));
            pool.invalidate(0, 0); // centre generated synchronously meanwhile
            releaseBatch.countDown();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (pool.generated() < 8 && System.nanoTime() < deadline) {
                Thread.sleep(5);
            }
            assertEquals(8, pool.generated()); // invalidated centre was dropped
            assertEquals(8, pool.cachedCount());
            assertTrue(pool.poll(0, 0).isEmpty());
            assertEquals("chunk-1,1", pool.poll(1, 1).orElseThrow());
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

    // --- Accumulating coalescing (q-superchunk-port-0074) ---

    private static TerrainPrefetchPool.BatchGenerator<String> recordingBatch(
            java.util.List<Integer> batchSizes) {
        return positions -> {
            synchronized (batchSizes) {
                batchSizes.add(positions.size());
            }
            java.util.Map<Long, String> out = new java.util.HashMap<>();
            for (int[] p : positions) {
                out.put(TerrainPrefetchPool.key(p[0], p[1]), "chunk-" + p[0] + "," + p[1]);
            }
            return out;
        };
    }

    @Test
    void coalescingAccumulatesLoneArrivalsUntilThreshold() throws Exception {
        java.util.List<Integer> batchSizes = new java.util.ArrayList<>();
        try (TerrainPrefetchPool<String> pool = new TerrainPrefetchPool<>(2, 64,
                (x, z) -> "single", recordingBatch(batchSizes), 4, 60_000, 64, 32)) {
            // Lone fresh1 arrivals (radius 0), as measured dominant in q-0073.
            pool.prefetch(0, 0, 0, null);
            pool.prefetch(1, 0, 0, null);
            pool.prefetch(2, 0, 0, null);
            assertEquals(3, pool.pendingCount());
            assertEquals(0, pool.generated()); // nothing dispatched below threshold
            pool.prefetch(3, 0, 0, null); // reaches threshold 4 -> one batch
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (pool.generated() < 4 && System.nanoTime() < deadline) {
                Thread.sleep(5);
            }
            assertEquals(4, pool.generated());
            assertEquals(java.util.List.of(4), batchSizes);
            assertEquals(0, pool.pendingCount());
            assertEquals("chunk-2,0", pool.poll(2, 0).orElseThrow());
        }
    }

    @Test
    void coalescingDwellExpiryFlushesBelowThreshold() throws Exception {
        java.util.List<Integer> batchSizes = new java.util.ArrayList<>();
        try (TerrainPrefetchPool<String> pool = new TerrainPrefetchPool<>(2, 64,
                (x, z) -> "single", recordingBatch(batchSizes), 8, 50, 64, 32)) {
            pool.prefetch(0, 0, 0, null);
            pool.prefetch(1, 0, 0, null);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (pool.generated() < 2 && System.nanoTime() < deadline) {
                Thread.sleep(5);
            }
            assertEquals(2, pool.generated());
            assertEquals(java.util.List.of(2), batchSizes);
        }
    }

    @Test
    void coalescingUrgentFlushPullsRequestedPositionSynchronously() throws Exception {
        // q-0075: urgent demand below threshold extracts ONLY the requested
        // position (single generator path); the rest keep accumulating so
        // batches are not sliced to small K.
        java.util.List<Integer> batchSizes = new java.util.ArrayList<>();
        try (TerrainPrefetchPool<String> pool = new TerrainPrefetchPool<>(2, 64,
                (x, z) -> "single-" + x + "," + z, recordingBatch(batchSizes),
                8, 60_000, 64, 32)) {
            pool.prefetch(0, 0, 0, null);
            pool.prefetch(1, 0, 0, null);
            pool.prefetch(2, 0, 0, null);
            assertFalse(pool.flushPendingFor(9, 9)); // not pending
            assertTrue(pool.flushPendingFor(1, 0)); // server sync demand
            // Synchronous: requested chunk is cached before the call returns.
            assertEquals("single-1,0", pool.poll(1, 0).orElseThrow());
            assertEquals(java.util.List.of(), batchSizes); // no batch sliced
            assertEquals(2, pool.pendingCount()); // remainder still accumulating
            // Accumulation continues to a full-size threshold batch.
            for (int i = 3; i < 9; i++) {
                pool.prefetch(i, 0, 0, null);
            }
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (batchSizes.isEmpty() && System.nanoTime() < deadline) {
                Thread.sleep(5);
            }
            assertEquals(java.util.List.of(8), batchSizes);
            assertEquals(0, pool.pendingCount());
        }
    }

    @Test
    void coalescingAdmissionCapBoundsInFlightPlusPending() throws Exception {
        java.util.List<Integer> batchSizes = new java.util.ArrayList<>();
        try (TerrainPrefetchPool<String> pool = new TerrainPrefetchPool<>(2, 64,
                (x, z) -> "single", recordingBatch(batchSizes), 8, 60_000, 3, 32)) {
            for (int i = 0; i < 6; i++) {
                pool.prefetch(i, 0, 0, null);
            }
            assertEquals(3, pool.pendingCount()); // cap = 3
            assertEquals(3, pool.coalesceDroppedCap());
            assertFalse(pool.isInFlightOrCached(5, 0)); // dropped, reschedulable
            assertTrue(pool.flushPendingFor(0, 0)); // extracts only (0,0)
            assertEquals(2, pool.pendingCount());
            pool.prefetch(5, 0, 0, null); // room again after extraction
            assertEquals(3, pool.pendingCount());
        }
    }

    @Test
    void offsetDwellScalesByDiscoveryOffset() {
        long base = TimeUnit.MILLISECONDS.toNanos(1200);
        // Disabled (default): uniform dwell regardless of offset.
        assertEquals(base, TerrainPrefetchPool.dwellNanosFor(base, false, 2));
        assertEquals(base, TerrainPrefetchPool.dwellNanosFor(base, false, 1));
        assertEquals(base, TerrainPrefetchPool.dwellNanosFor(base, false, 0));
        // Enabled: corner (distSq>=2) 2x = 2400ms, edge/centre base/4 = 300ms.
        assertEquals(TimeUnit.MILLISECONDS.toNanos(2400),
                TerrainPrefetchPool.dwellNanosFor(base, true, 2));
        assertEquals(TimeUnit.MILLISECONDS.toNanos(2400),
                TerrainPrefetchPool.dwellNanosFor(base, true, 8));
        assertEquals(TimeUnit.MILLISECONDS.toNanos(300),
                TerrainPrefetchPool.dwellNanosFor(base, true, 1));
        assertEquals(TimeUnit.MILLISECONDS.toNanos(300),
                TerrainPrefetchPool.dwellNanosFor(base, true, 0));
        // Zero base stays zero in both modes (dwell flush immediate).
        assertEquals(0, TerrainPrefetchPool.dwellNanosFor(0, true, 2));
        assertEquals(0, TerrainPrefetchPool.dwellNanosFor(0, true, 1));
        // Separation modes (q-0088): edge-only shortens edge, corner stays base;
        // corner-only extends corner, edge stays base.
        assertEquals(base, TerrainPrefetchPool.dwellNanosFor(base, true, "edge", 2));
        assertEquals(base / 4, TerrainPrefetchPool.dwellNanosFor(base, true, "edge", 1));
        assertEquals(base * 2, TerrainPrefetchPool.dwellNanosFor(base, true, "corner", 2));
        assertEquals(base, TerrainPrefetchPool.dwellNanosFor(base, true, "corner", 1));
        assertEquals(base, TerrainPrefetchPool.dwellNanosFor(base, false, "edge", 1));
    }

    @Test
    void capDropNegativeCacheSuppressesReRegistrationUntilTtlExpiry() throws Exception {
        // q-superchunk-port-0094: cap-dropped positions must not be
        // re-registered by every following ring scan (q-0084 storm:
        // capDropped=199,202 at radius2), but admission retries after TTL.
        System.setProperty("superchunk.coalesce.capDropNegativeMs", "40");
        // Isolate the negative cache from the q-0102 ring scan memo.
        System.setProperty("superchunk.prefetch.ringScanMinIntervalMs", "0");
        try {
            TerrainPrefetchPool.BatchGenerator<String> batch = positions -> java.util.Map.of();
            // threshold 8 / dwell 60s: pending never flushes during the test.
            // cap 2: of the 9 ring positions 2 are admitted, 7 cap-dropped.
            try (TerrainPrefetchPool<String> pool = new TerrainPrefetchPool<>(2, 64,
                    (x, z) -> "single", batch, 8, 60_000, 2, 32)) {
                pool.prefetch(0, 0, 1, null);
                assertEquals(7, pool.coalesceDroppedCap());
                assertEquals(0, pool.capDropSuppressed());
                // Immediate re-scan: 2 in-flight skipped, 7 negative-suppressed,
                // no new cap-drop attempts.
                pool.prefetch(0, 0, 1, null);
                assertEquals(7, pool.coalesceDroppedCap());
                assertEquals(7, pool.capDropSuppressed());
                // After TTL (40ms + up to 127ms jitter) admission is retried
                // and the still-full cap drops them again.
                Thread.sleep(300);
                pool.prefetch(0, 0, 1, null);
                assertEquals(14, pool.coalesceDroppedCap());
            }
        } finally {
            System.clearProperty("superchunk.coalesce.capDropNegativeMs");
            System.clearProperty("superchunk.prefetch.ringScanMinIntervalMs");
        }
    }

    @Test
    void ringScanMemoSkipsSameCentreWithinInterval() throws Exception {
        // q-superchunk-port-0102: provideChunk fires prefetch ~10^8 times
        // per gen run against the same centres; re-scanning the same
        // centre+radius within the interval must not re-pay the known
        // judgement, but a different centre, a radius change, and the
        // interval expiring all scan normally. Interval 0 disables.
        System.setProperty("superchunk.prefetch.ringScanMinIntervalMs", "100");
        try {
            AtomicInteger knownCalls = new AtomicInteger();
            java.util.function.LongPredicate known = key -> {
                knownCalls.incrementAndGet();
                return true; // everything known: no generation, pure scan cost
            };
            try (TerrainPrefetchPool<String> pool = new TerrainPrefetchPool<>(1, 16,
                    (x, z) -> "chunk")) {
                java.util.concurrent.atomic.AtomicLong clock =
                        new java.util.concurrent.atomic.AtomicLong(1_000_000_000L);
                pool.setNanoClockForTest(clock::get);
                pool.prefetch(0, 0, 1, known);
                assertEquals(9, knownCalls.get());
                pool.prefetch(0, 0, 1, known); // memo skip
                assertEquals(9, knownCalls.get());
                pool.prefetch(5, 5, 1, known); // different centre scans
                assertEquals(18, knownCalls.get());
                pool.prefetch(0, 0, 2, known); // radius change scans
                assertEquals(18 + 25, knownCalls.get());
                pool.prefetch(0, 0, 2, known); // memo skip at new radius
                assertEquals(43, knownCalls.get());
                clock.addAndGet(101_000_000L); // interval expired
                pool.prefetch(0, 0, 2, known);
                assertEquals(43 + 25, knownCalls.get());
            }
            System.setProperty("superchunk.prefetch.ringScanMinIntervalMs", "0");
            try (TerrainPrefetchPool<String> pool = new TerrainPrefetchPool<>(1, 16,
                    (x, z) -> "chunk")) {
                pool.prefetch(0, 0, 1, known);
                pool.prefetch(0, 0, 1, known); // disabled: rescans
                assertEquals(68 + 18, knownCalls.get());
            }
        } finally {
            System.clearProperty("superchunk.prefetch.ringScanMinIntervalMs");
        }
    }
}
