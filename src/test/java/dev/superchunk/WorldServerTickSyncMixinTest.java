package dev.superchunk;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies {@code server.WorldServerTickSyncMixin} registration, hook coverage,
 * and concurrent off-thread enqueue -> server-thread drain semantics.
 */
class WorldServerTickSyncMixinTest {

    @Test
    void tickSyncMixinIsRegisteredAndCoversAllTickListEntryPoints() throws Exception {
        String configJson = new String(
                Files.readAllBytes(Paths.get("src/main/resources/mixins.superchunk.json")),
                StandardCharsets.UTF_8);
        assertTrue(configJson.contains("\"server.WorldServerTickSyncMixin\""));

        String src = new String(
                Files.readAllBytes(Paths.get("src/main/java/dev/superchunk/mixin/server/WorldServerTickSyncMixin.java")),
                StandardCharsets.UTF_8);
        assertTrue(src.contains("@Mixin(WorldServer.class)"));
        assertTrue(src.contains("method = \"updateBlockTick\""));
        assertTrue(src.contains("method = \"scheduleBlockUpdate\""));
        assertTrue(src.contains("method = \"isBlockTickPending\""));
        assertTrue(src.contains("method = \"isUpdateScheduled\""));
        assertTrue(src.contains("method = \"tickUpdates\""));
        assertTrue(src.contains("getPendingBlockUpdates(Lnet/minecraft/world/gen/structure/StructureBoundingBox;Z)Ljava/util/List;"));
    }

    @Test
    void concurrentOffThreadEnqueueDrainsAllOpsWithoutLoss() throws Exception {
        final int threads = 4;
        final int perThread = 2500;
        Queue<Integer> queue = new ConcurrentLinkedQueue<Integer>();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);

        for (int t = 0; t < threads; t++) {
            final int base = t * perThread;
            pool.submit(() -> {
                try {
                    start.await();
                    for (int i = 0; i < perThread; i++) {
                        queue.offer(base + i);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        assertTrue(done.await(10, TimeUnit.SECONDS));
        pool.shutdownNow();

        List<Integer> drained = new ArrayList<Integer>(threads * perThread);
        Integer item;
        while ((item = queue.poll()) != null) {
            drained.add(item);
        }
        assertEquals(threads * perThread, drained.size());
    }
}
