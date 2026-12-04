package dev.superchunk.chunkio;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class AsyncAnvilIoTest {

    @Test
    void stripedTasksRunInOrderPerStripe() throws Exception {
        AsyncAnvilIo io = AsyncAnvilIo.get(4);
        try {
            List<Integer> order = new CopyOnWriteArrayList<>();
            List<CompletableFuture<Void>> futures = new ArrayList<>();
            for (int i = 0; i < 50; i++) {
                final int v = i;
                futures.add(io.submitStriped(42L, () -> order.add(v)));
            }
            CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]))
                    .get(10, TimeUnit.SECONDS);
            List<Integer> expected = new ArrayList<>();
            for (int i = 0; i < 50; i++) {
                expected.add(i);
            }
            assertEquals(expected, order);
        } finally {
            AsyncAnvilIo.shutdownShared();
        }
    }

    @Test
    void differentStripesRunInParallel() throws Exception {
        AsyncAnvilIo io = AsyncAnvilIo.get(4);
        try {
            CountDownLatch bothInside = new CountDownLatch(2);
            List<CompletableFuture<Void>> futures = new ArrayList<>();
            for (long stripe : new long[]{1L, 2L}) {
                futures.add(io.submitStriped(stripe, () -> {
                    bothInside.countDown();
                    try {
                        // Only releases when the other stripe's task is also running.
                        assertTrue(bothInside.await(5, TimeUnit.SECONDS));
                    } catch (InterruptedException e) {
                        throw new RuntimeException(e);
                    }
                }));
            }
            CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]))
                    .get(10, TimeUnit.SECONDS);
            assertEquals(0, io.failed());
        } finally {
            AsyncAnvilIo.shutdownShared();
        }
    }

    @Test
    void failedStripedTaskDoesNotJamStripe() throws Exception {
        AsyncAnvilIo io = AsyncAnvilIo.get(2);
        try {
            io.submitStriped(7L, () -> {
                throw new IllegalStateException("boom");
            });
            List<String> ran = Collections.synchronizedList(new ArrayList<>());
            io.submitStriped(7L, () -> ran.add("after")).get(10, TimeUnit.SECONDS);
            assertEquals(List.of("after"), ran);
            assertEquals(1, io.failed());
        } finally {
            AsyncAnvilIo.shutdownShared();
        }
    }

    @Test
    void submitReturnsValuesAndCountsCompletions() throws Exception {
        AsyncAnvilIo io = AsyncAnvilIo.get(2);
        try {
            assertEquals(21, io.submit(() -> 21).get(10, TimeUnit.SECONDS));
            assertEquals(1, io.completed());
        } finally {
            AsyncAnvilIo.shutdownShared();
        }
    }
}
