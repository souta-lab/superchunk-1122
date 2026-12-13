package dev.superchunk.com.ishland.c2me.base.common;

import dev.superchunk.config.SuperChunkConfig;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The single executor authority (upstream
 * {@code com.ishland.c2me.base.common.GlobalExecutors}, adapted to
 * 1.12.2).
 *
 * <p>Upstream, C2ME's thread pools are not created ad-hoc by each
 * subsystem: they come from {@code GlobalExecutors}, which owns the
 * parallelism formula and the pools' lifecycle. The first port left
 * every subsystem (prefetch, populate, async IO) calling
 * {@code Executors.newFixedThreadPool} on its own, so sizing was
 * decided per call site and no single place owned naming or
 * shutdown. This class is that single place:
 *
 * <ul>
 *   <li><b>Sizing authority:</b> {@link #parallelism()} is the one
 *       resolution of the {@code worldgen.threads} formula
 *       ({@code auto} = {@code max(1, min(8, cpus-1))}, see
 *       {@link SuperChunkConfig}); {@link #populateParallelism()}
 *       resolves {@code worldgen.populateThreads} the same way.
 *       Call sites pass those values (or a contract-pinned size) to
 *       {@link #createPool(int, String)} instead of resolving or
 *       inventing sizes themselves.</li>
 *   <li><b>Creation authority:</b> every subsystem pool is created
 *       through {@link #createPool(int, String)} — one thread
 *       factory (daemon threads, uniform naming, lowered priority)
 *       and one registry of live pools.</li>
 *   <li><b>Lifecycle:</b> {@link #init(SuperChunkConfig)} is called
 *       from {@code SuperChunkMod.onPreInit}; {@link #shutdownAll()}
 *       from {@code onServerStopping} tears down every registered
 *       pool. Consumers keep their own {@code close()} semantics
 *       (a closing pool still stops its own threads — its tasks may
 *       be blocked on world state that is going away), and pools are
 *       per-consumer instances because pool size is part of some
 *       consumers' contract (the prefetch pool's serial mode).</li>
 * </ul>
 *
 * <p>The chunk-system scheduler's workers deliberately do not come
 * from here: they are blocking loops owned per provider by FlowSched's
 * {@code ExecutorManager} — a fixed task pool cannot host blocking
 * loops without starving its tasks.
 */
public final class GlobalExecutors {

    private static volatile SuperChunkConfig config;
    private static final Set<ExecutorService> LIVE_POOLS = ConcurrentHashMap.newKeySet();

    private GlobalExecutors() {
    }

    /** Stores the loaded config as the sizing authority. Called once from preInit. */
    public static synchronized void init(SuperChunkConfig cfg) {
        config = cfg;
    }

    private static SuperChunkConfig config() {
        SuperChunkConfig cfg = config;
        return cfg != null ? cfg : SuperChunkConfig.defaults();
    }

    /** The one resolution of the {@code worldgen.threads} parallelism formula. */
    public static int parallelism() {
        return config().worldgenThreads();
    }

    /** The one resolution of the {@code worldgen.populateThreads} formula. */
    public static int populateParallelism() {
        return config().populateThreads();
    }

    /**
     * Creates a fixed pool under this authority: uniform thread
     * factory, registered for {@link #shutdownAll()}. The caller owns
     * the returned pool's lifecycle (including shutting it down on
     * close); the registry only guarantees the server-stop backstop.
     */
    public static ExecutorService createPool(int threads, String namePrefix) {
        int n = Math.max(1, threads);
        ThreadFactory factory = new ThreadFactory() {
            private final AtomicInteger seq = new AtomicInteger();

            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, namePrefix + seq.incrementAndGet());
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            }
        };
        ExecutorService pool = Executors.newFixedThreadPool(n, factory);
        LIVE_POOLS.add(pool);
        return pool;
    }

    /** Number of pools created through this authority and not yet shut down. */
    public static int livePoolCount() {
        int count = 0;
        for (ExecutorService pool : LIVE_POOLS) {
            if (!pool.isShutdown()) {
                count++;
            }
        }
        return count;
    }

    /** Shuts down every registered pool. Pools created afterwards work normally. */
    public static synchronized void shutdownAll() {
        for (ExecutorService pool : LIVE_POOLS) {
            pool.shutdownNow();
        }
        LIVE_POOLS.clear();
    }
}
