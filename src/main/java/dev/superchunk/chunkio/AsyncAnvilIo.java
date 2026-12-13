package dev.superchunk.chunkio;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import dev.superchunk.com.ishland.c2me.base.common.GlobalExecutors;

/**
 * Async Anvil Chunk IO executor (Phase 1B).
 *
 * <p>Vanilla 1.12.2 funnels every chunk save through the single {@code File IO Thread}
 * ({@code ThreadedFileIOBase}), which calls {@code AnvilChunkLoader.writeNextIO()} for
 * exactly one chunk per pass. The expensive part of that call — NBT serialisation output
 * plus zlib compression inside {@code RegionFile} — is pure CPU work on already-built
 * {@code NBTTagCompound} snapshots, so it parallelises safely as long as writes that
 * target the <em>same</em> region file stay serialised ({@code RegionFile} is not
 * thread-safe). This class provides that discipline:
 *
 * <ul>
 *   <li>{@link #submit(Callable)} — plain parallel work (reads, decompression).</li>
 *   <li>{@link #submitStriped(long, Runnable)} — tasks chained per stripe key: tasks
 *       sharing a stripe run strictly in submission order, tasks on different stripes
 *       run in parallel on the pool. The Anvil mixin stripes by region file
 *       (directory + region coordinates), so two chunks in the same region file can
 *       never be written concurrently, while different region files proceed in
 *       parallel.</li>
 * </ul>
 *
 * <p>Backpressure: the pool is a cached-style executor with daemon threads; striped
 * chains are held in futures, never in an unbounded hand-off queue of runnables, and
 * callers that need completion (the IO drain) wait on the returned future, which
 * naturally throttles submission to completion rate.
 *
 * <p>Read side (q-superchunk-port-0220 / q-superchunk-port-0249): the
 * caller this pool was waiting for is the chunk system's BASE stage.
 * {@code ChunkSystem.materialize} is future-based — the FlowSched
 * scheduler chains on the returned future instead of joining it — so
 * with {@code chunkio.async} on (off by default), the stage's disk half
 * ({@code isChunkGeneratedAt} + {@code IChunkLoader.loadChunk}) is
 * submitted here and the scheduler worker is released until the load
 * lands. The vanilla synchronous load path
 * ({@code ChunkProviderServer.loadChunk} and its callback form) is not
 * routed through this pool: those callers join immediately, so an
 * offload would only add a hop and change the failure shape.
 *
 * <p>History note: an earlier closure of q-0249 argued that Forge
 * 1.12.2's own async chunk loading made a SuperChunk read offload
 * unnecessary and unsafe. The port audit's re-review (§14) could not
 * establish that claim against the originals, so it does not stand as
 * a reason; the wiring above is justified on its own terms — it moves
 * only the chunk system's own future-based stage, keeps the
 * {@code loadChunk} call itself unchanged (same loader, same failure
 * folding to generation), and leaves Forge's callback load path, its
 * dormant-chunk restore and the {@code ChunkDataEvent.Load} ordering
 * entirely alone.
 */
public final class AsyncAnvilIo {

    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-AsyncIO");

    private static volatile AsyncAnvilIo instance;

    private final ExecutorService pool;
    private final ConcurrentHashMap<Long, CompletableFuture<Void>> stripeTails = new ConcurrentHashMap<>();
    private final AtomicLong submitted = new AtomicLong();
    private final AtomicLong completed = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();
    private volatile boolean shutdown;

    private AsyncAnvilIo(int threads) {
        // Created through the GlobalExecutors authority, sized by its
        // parallelism formula (the one resolution of worldgen.threads);
        // the {@code threads} argument is retained for call-site
        // compatibility. This class is a JVM singleton, so the pool is
        // effectively global; its lifecycle is the server-stop
        // backstop plus shutdownShared().
        this.pool = GlobalExecutors.createPool(GlobalExecutors.parallelism(), "SuperChunk-AsyncIO-");
        LOGGER.info("AsyncAnvilIo started with {} worker threads", GlobalExecutors.parallelism());
    }

    /** Returns the shared instance, creating it with the given worker count on first use. */
    /** The shared instance; pool sizing is owned by GlobalExecutors. */
    public static AsyncAnvilIo get() {
        return get(0);
    }

    public static AsyncAnvilIo get(int threads) {
        AsyncAnvilIo local = instance;
        if (local == null) {
            synchronized (AsyncAnvilIo.class) {
                local = instance;
                if (local == null) {
                    local = new AsyncAnvilIo(threads);
                    instance = local;
                }
            }
        }
        return local;
    }

    /** Test hook / shutdown path: drops the shared instance after shutting it down. */
    public static synchronized void shutdownShared() {
        if (instance != null) {
            instance.shutdown();
            instance = null;
        }
    }

    public <T> CompletableFuture<T> submit(Callable<T> task) {
        submitted.incrementAndGet();
        return CompletableFuture.supplyAsync(() -> {
            try {
                T result = task.call();
                completed.incrementAndGet();
                return result;
            } catch (Exception e) {
                failed.incrementAndGet();
                throw new RuntimeException(e);
            }
        }, pool);
    }

    /**
     * Runs {@code task} after every previously submitted task with the same
     * {@code stripe} has finished. Stripes are independent: different stripes may run
     * concurrently. The returned future completes when this task has run.
     */
    public CompletableFuture<Void> submitStriped(long stripe, Runnable task) {
        submitted.incrementAndGet();
        CompletableFuture<Void> next = stripeTails.compute(stripe, (key, tail) -> {
            CompletableFuture<Void> base = (tail == null)
                    ? CompletableFuture.completedFuture(null)
                    : tail.handle((ok, err) -> null); // a failed predecessor must not jam the stripe
            return base.thenRunAsync(() -> {
                try {
                    task.run();
                    completed.incrementAndGet();
                } catch (Throwable t) {
                    failed.incrementAndGet();
                    LOGGER.error("Striped IO task failed (stripe {})", stripe, t);
                    throw t;
                }
            }, pool);
        });
        // Drop the tail entry once it is the last one for the stripe, to bound map growth.
        next.whenComplete((ok, err) -> stripeTails.remove(stripe, next));
        return next;
    }

    /** Waits for all currently chained tasks of the given stripes to finish. */
    public void awaitStripes(Iterable<Long> stripes) {
        for (Long stripe : stripes) {
            CompletableFuture<Void> tail = stripeTails.get(stripe);
            if (tail != null) {
                tail.join();
            }
        }
    }

    public long submitted() {
        return submitted.get();
    }

    public long completed() {
        return completed.get();
    }

    public long failed() {
        return failed.get();
    }

    public int activeStripes() {
        return stripeTails.size();
    }

    public boolean isShutdown() {
        return shutdown;
    }

    public void shutdown() {
        shutdown = true;
        pool.shutdown();
        try {
            if (!pool.awaitTermination(10, TimeUnit.SECONDS)) {
                pool.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            pool.shutdownNow();
        }
    }
}
