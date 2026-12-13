package dev.superchunk.com.ishland.flowsched.executor;

import dev.superchunk.com.ishland.flowsched.executor.ExecutorManager;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ExecutorManagerTest {

    @Test
    void higherPriorityRunsFirstOnSingleWorker() throws Exception {
        ExecutorManager manager = new ExecutorManager(1, "Test-ExecMgr");
        try {
            CountDownLatch gate = new CountDownLatch(1);
            List<String> order = new CopyOnWriteArrayList<>();
            // Occupy the single worker so the rest queue up.
            manager.execute(() -> {
                try {
                    gate.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                order.add("gate");
            }, 0);
            manager.execute(() -> order.add("low"), 1);
            manager.execute(() -> order.add("high"), 100);
            manager.execute(() -> order.add("mid"), 50);
            gate.countDown();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (order.size() < 4 && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertEquals(List.of("gate", "high", "mid", "low"), order);
            assertEquals(4, manager.submitted());
        } finally {
            manager.shutdown();
        }
    }

    @Test
    void submitReturnsFutureWithValue() throws Exception {
        ExecutorManager manager = new ExecutorManager(2, "Test-ExecMgr2");
        try {
            CompletableFuture<String> future = manager.submit(() -> "ok", 10);
            assertEquals("ok", future.get(10, TimeUnit.SECONDS));
            // The completed counter is bumped by the wrapper just after
            // the body completes the future; poll briefly instead of
            // racing it.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (manager.completed() < 1 && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertTrue(manager.completed() >= 1);
        } finally {
            manager.shutdown();
        }
    }
}
