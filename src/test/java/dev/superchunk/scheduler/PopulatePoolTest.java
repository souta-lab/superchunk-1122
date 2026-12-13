package dev.superchunk.scheduler;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Held-submission dedup contract (the populateParallel default-on fix):
 * a held entry must not re-execute across joins and re-submits while its
 * release check says the key is unsettled, and must become schedulable
 * again once the check releases.
 */
class PopulatePoolTest {

    @Test
    void heldEntryRunsOnceAcrossResubmitsWhileUnreleased() throws Exception {
        try (PopulatePool pool = new PopulatePool(1)) {
            AtomicInteger runs = new AtomicInteger();
            AtomicBoolean released = new AtomicBoolean();
            CompletableFuture<Void> first = pool.submitHeld(7L, runs::incrementAndGet, released::get);
            first.get(5, TimeUnit.SECONDS);
            // Repeated scans re-offer the same key: no new execution.
            for (int i = 0; i < 5; i++) {
                CompletableFuture<Void> again = pool.submitHeld(7L, runs::incrementAndGet, released::get);
                assertSame(first, again);
                again.get(5, TimeUnit.SECONDS);
            }
            assertEquals(1, runs.get());
            assertEquals(1, pool.submitted());
            assertTrue(pool.isTracked(7L));
        }
    }

    @Test
    void heldEntryReschedulesAfterRelease() throws Exception {
        try (PopulatePool pool = new PopulatePool(1)) {
            AtomicInteger runs = new AtomicInteger();
            AtomicBoolean released = new AtomicBoolean();
            pool.submitHeld(9L, runs::incrementAndGet, released::get).get(5, TimeUnit.SECONDS);
            released.set(true);
            pool.submitHeld(9L, runs::incrementAndGet, released::get).get(5, TimeUnit.SECONDS);
            assertEquals(2, runs.get());
            assertEquals(2, pool.submitted());
        }
    }

    @Test
    void joinKeepsActiveHoldAndDropsReleasedHold() throws Exception {
        try (PopulatePool pool = new PopulatePool(1)) {
            AtomicBoolean released = new AtomicBoolean();
            pool.submitHeld(11L, () -> { }, released::get).get(5, TimeUnit.SECONDS);
            pool.join(11L);
            assertTrue(pool.isTracked(11L), "active hold must survive join");
            released.set(true);
            pool.join(11L);
            assertFalse(pool.isTracked(11L), "released hold must be dropped by join");
        }
    }

    @Test
    void plainSubmitStillReschedulesAfterCompletion() throws Exception {
        try (PopulatePool pool = new PopulatePool(1)) {
            AtomicInteger runs = new AtomicInteger();
            pool.submit(13L, runs::incrementAndGet).get(5, TimeUnit.SECONDS);
            pool.submit(13L, runs::incrementAndGet).get(5, TimeUnit.SECONDS);
            assertEquals(2, runs.get());
        }
    }

    @Test
    void plainSubmitDoesNotRescheduleActiveHold() throws Exception {
        try (PopulatePool pool = new PopulatePool(1)) {
            AtomicInteger runs = new AtomicInteger();
            AtomicBoolean released = new AtomicBoolean();
            pool.submitHeld(15L, runs::incrementAndGet, released::get).get(5, TimeUnit.SECONDS);
            pool.submit(15L, runs::incrementAndGet).get(5, TimeUnit.SECONDS);
            assertEquals(1, runs.get());
        }
    }
}
