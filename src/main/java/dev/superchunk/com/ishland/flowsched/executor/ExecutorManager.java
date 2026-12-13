package dev.superchunk.com.ishland.flowsched.executor;

import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Priority-aware worker pool (upstream
 * {@code com.ishland.flowsched.executor.ExecutorManager}, rewritten for
 * the 1.12.2 port).
 *
 * <p>Upstream, FlowSched's scheduling stack does not spawn raw threads:
 * worker capacity is owned by an {@code ExecutorManager}, which runs
 * submitted work on a fixed set of named workers ordered by task
 * priority (higher first, FIFO within one priority). This port keeps
 * that shape: the {@link
 * dev.superchunk.com.ishland.flowsched.scheduler.StatusAdvancingScheduler}
 * runs its worker loops through a dedicated manager instance, and the
 * manager is the single place that creates, names and shuts down those
 * threads.
 *
 * <p>Long-running tasks (the scheduler's worker loops) are submitted
 * once at {@link Integer#MAX_VALUE} priority and occupy their workers
 * for the manager's lifetime; ordinary tasks interleave by priority on
 * any additional capacity. A manager is therefore normally dedicated to
 * one consumer — sharing one between a blocking-loop consumer and
 * short tasks would starve the short tasks, exactly as upstream's
 * per-system managers do.
 *
 * <p>Threading: workers are daemon threads so a leaked manager can
 * never keep the JVM alive; {@link #shutdown()} still interrupts them
 * deterministically.
 */
public final class ExecutorManager {

    private static final class PrioritizedTask implements Comparable<PrioritizedTask>, Runnable {
        private final Runnable body;
        private final int priority;
        private final long seq;

        PrioritizedTask(Runnable body, int priority, long seq) {
            this.body = body;
            this.priority = priority;
            this.seq = seq;
        }

        @Override
        public int compareTo(PrioritizedTask other) {
            int byPriority = Integer.compare(other.priority, this.priority); // higher first
            return byPriority != 0 ? byPriority : Long.compare(this.seq, other.seq); // FIFO within priority
        }

        @Override
        public void run() {
            this.body.run();
        }
    }

    private final ThreadPoolExecutor executor;
    private final AtomicLong sequencer = new AtomicLong();
    private final AtomicLong submitted = new AtomicLong();
    private final AtomicLong completed = new AtomicLong();

    /**
     * @param workerCount fixed worker count; must be &gt;= 1
     * @param threadNamePrefix worker thread name prefix (workers are
     *                         named {@code prefix-N} in creation order)
     */
    public ExecutorManager(int workerCount, String threadNamePrefix) {
        if (workerCount < 1) {
            throw new IllegalArgumentException("workerCount must be >= 1");
        }
        Objects.requireNonNull(threadNamePrefix, "threadNamePrefix");
        ThreadFactory factory = new ThreadFactory() {
            private final AtomicInteger seq = new AtomicInteger();

            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, threadNamePrefix + "-" + seq.incrementAndGet());
                t.setDaemon(true);
                return t;
            }
        };
        this.executor = new ThreadPoolExecutor(
                workerCount, workerCount, 0L, TimeUnit.MILLISECONDS,
                new PriorityBlockingQueue<>(), factory);
    }

    /** Queues {@code task} at the given priority (higher runs first). */
    public void execute(Runnable task, int priority) {
        Objects.requireNonNull(task, "task");
        this.submitted.incrementAndGet();
        this.executor.execute(new PrioritizedTask(() -> {
            try {
                task.run();
            } finally {
                this.completed.incrementAndGet();
            }
        }, priority, this.sequencer.incrementAndGet()));
    }

    /** Queues {@code task} at the given priority and returns its future. */
    public <T> CompletableFuture<T> submit(Callable<T> task, int priority) {
        Objects.requireNonNull(task, "task");
        CompletableFuture<T> future = new CompletableFuture<>();
        execute(() -> {
            try {
                future.complete(task.call());
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        }, priority);
        return future;
    }

    public int workerCount() {
        return this.executor.getCorePoolSize();
    }

    public long submitted() {
        return this.submitted.get();
    }

    public long completed() {
        return this.completed.get();
    }

    public boolean isShutdown() {
        return this.executor.isShutdown();
    }

    /** Interrupts the workers and drops queued tasks. */
    public void shutdown() {
        this.executor.shutdownNow();
    }
}
