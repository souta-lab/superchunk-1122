package dev.superchunk.notickvd.common;

import net.minecraft.util.math.ChunkPos;
import net.minecraft.server.management.PlayerChunkMap;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * 1.12.2 transcription of upstream {@code notickvd.common.NoTickSystem}.
 *
 * <p>Upstream was constructed with the 1.21 {@code ChunkMap} and ran its
 * loader ticks on C2ME's {@code GlobalExecutors.asyncScheduler}. The 1.12.2
 * counterpart holder is {@link PlayerChunkMap}; the scheduler is a private
 * single-thread daemon executor owned by this class (one thread preserves
 * the upstream single-scheduler-thread discipline for the loader).
 *
 * <p>Note (1.12.2): Upstream also carried SuperChunk's predictiveGen corridor loader
 * (fed from a ChunkMap tick mixin in another module). In the 1.12.2 tree the
 * ported tracker publishes directly to its own loader (see the predictive
 * feeds section below), so those feed methods keep the upstream signatures
 * as deliberate no-ops.
 */
public class NoTickSystem {

    private static final Executor SCHEDULER = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "superchunk-notickvd-scheduler");
            t.setDaemon(true);
            return t;
        }
    });

    private final PlayerNoTickLoader playerNoTickLoader;
    private final ConcurrentLinkedQueue<Runnable> pendingActionsOnScheduler = new ConcurrentLinkedQueue<>();
    final ConcurrentLinkedQueue<Runnable> mainBeforeTicketTicks = new ConcurrentLinkedQueue<>();
    final ConcurrentLinkedQueue<Runnable> mainAfterTicketTicks = new ConcurrentLinkedQueue<>();

    private final java.util.concurrent.atomic.AtomicBoolean isTicking = new java.util.concurrent.atomic.AtomicBoolean();
    final Executor executor = SCHEDULER;
    private volatile boolean pendingPurge = false;
    private volatile long age = 0;

    public NoTickSystem(PlayerChunkMap playerChunkMap) {
        Config.init();
        this.playerNoTickLoader = new PlayerNoTickLoader(playerChunkMap, this);
    }

    public void addPlayerSource(ChunkPos chunkPos) {
        this.pendingActionsOnScheduler.add(() -> this.playerNoTickLoader.addSource(chunkPos));
    }

    public void removePlayerSource(ChunkPos chunkPos) {
        this.pendingActionsOnScheduler.add(() -> this.playerNoTickLoader.removeSource(chunkPos));
    }

    public void setNoTickViewDistance(int viewDistance) {
        this.pendingActionsOnScheduler.add(() -> this.playerNoTickLoader.setViewDistance(viewDistance));
    }

    // ===== Predictive feeds (upstream SuperChunk player.predictiveGen) =====
    // Resolved (peripheral wiring pass): upstream forwarded these to a
    // PredictiveChunkLoader sharing this scheduler queue and the
    // mainBeforeTicketTicks queue. In the 1.12.2 tree the ported
    // PredictiveGenTracker is driven by MixinPlayerChunkMapPredictiveGen and
    // publishes directly to its own PredictiveChunkLoader on the server
    // thread, so nothing calls these methods; they are retained as no-ops
    // purely to preserve the upstream API shape.

    public void superchunk$predictiveUpdate(UUID playerId, double x, double z, double vxPerTick, double vzPerTick) {
        // Intentionally a no-op; see the section comment above.
    }

    public void superchunk$predictivePosition(UUID playerId, double x, double z) {
        // Intentionally a no-op; see the section comment above.
    }

    public void superchunk$predictiveRemove(UUID playerId) {
        // Intentionally a no-op; see the section comment above.
    }

    public void superchunk$predictivePurge(UUID playerId) {
        // Intentionally a no-op; see the section comment above.
    }

    /**
     * Lets a companion loader enqueue its main-thread ticket actions onto the
     * same before-ticket-ticks queue {@link PlayerNoTickLoader} uses.
     */
    public void superchunk$runBeforeTicketTicks(Runnable runnable) {
        this.mainBeforeTicketTicks.add(runnable);
    }

    public void beforeTicketTicks() {
        drainQueue(this.mainBeforeTicketTicks);
    }

    public void afterTicketTicks() {
        drainQueue(this.mainAfterTicketTicks);
    }

    public void tick() {
        scheduleTick();
    }

    private void scheduleTick() {
        if (!this.pendingActionsOnScheduler.isEmpty() && this.isTicking.compareAndSet(false, true)) {
            List<Runnable> tasks = new ArrayList<>(this.pendingActionsOnScheduler.size() + 3);
            {
                Runnable r;
                while ((r = this.pendingActionsOnScheduler.poll()) != null) {
                    tasks.add(r);
                }
            }
            executor.execute(() -> {
                try {
                    for (Runnable task : tasks) {
                        try {
                            task.run();
                        } catch (Throwable t) {
                            t.printStackTrace();
                        }
                    }

                    this.playerNoTickLoader.tick();
                    if (!this.pendingActionsOnScheduler.isEmpty() || !tasks.isEmpty()) scheduleTick(); // run more tasks
                } finally {
                    this.isTicking.set(false);
                }
            });
        }
    }

    private void drainQueue(ConcurrentLinkedQueue<Runnable> queue) {
        Runnable runnable;
        while ((runnable = queue.poll()) != null) {
            try {
                runnable.run();
            } catch (Throwable t) {
                t.printStackTrace();
            }
        }
    }

    public void runPurge(long age) {
        this.age = age;
        this.pendingPurge = true;
    }

    public long getPendingLoadsCount() {
        return this.playerNoTickLoader.getPendingLoadsCount();
    }

    /** Diagnostic gauge: size of the no-tick ring for this world. */
    /** q-superchunk-port-0277: whether the no-tick loader holds this chunk. */
    public boolean isManagedChunk(int x, int z) {
        return this.playerNoTickLoader.isManagedChunk(ChunkPos.asLong(x, z));
    }

    public int getManagedChunksCount() {
        return this.playerNoTickLoader.getManagedChunksCount();
    }

    public void close() {
        this.playerNoTickLoader.close();
        executor.execute(() -> {
            try {
                this.playerNoTickLoader.tick();
            } catch (Throwable t) {
                t.printStackTrace();
            }
        });
    }
}
