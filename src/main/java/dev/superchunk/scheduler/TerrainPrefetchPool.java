package dev.superchunk.scheduler;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Parallel Phase 1 terrain prefetch pool (Phase 1B).
 *
 * <p>Vanilla 1.12.2 generates a chunk synchronously inside
 * {@code ChunkProviderServer.provideChunk} on the server thread, so flying or
 * pre-generating stalls the tick loop on every new chunk. This pool runs
 * {@code IChunkGenerator.generateChunk} (Phase 1 only — never {@code populate}) ahead
 * of demand on worker threads and caches the finished chunks in a bounded map; the
 * server thread then only pays for {@code onLoad} + {@code populate} when it consumes
 * a prefetched chunk.
 *
 * <p><b>Thread-safety contract.</b> Vanilla generators are <em>not</em> thread-safe:
 * {@code ChunkGeneratorOverworld} keeps a shared {@code Random}, a shared
 * {@code depthBuffer} and shared {@code MapGenStructure} instances that
 * {@code generateChunk} mutates. The {@link Generator} callback supplied by the mixin
 * wiring therefore serialises generation per generator instance (one lock per
 * generator). The parallelism this pool provides is (a) generation overlapping the
 * server thread's tick/populate/save work instead of blocking it, and (b) independent
 * generators (different dimensions) generating truly in parallel. Combined with the
 * Phase 1A thread-local {@code IntCache}, biome layer computation inside a generation
 * no longer serialises on a global monitor either.
 *
 * <p>This class is deliberately Minecraft-free (keys are {@code ChunkPos.asLong}
 * values) so the scheduling core is unit-testable in isolation.
 *
 * @param <T> generated chunk type
 */
public final class TerrainPrefetchPool<T> implements AutoCloseable {

    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-Prefetch");

    /** Generates one chunk. Implementations must be safe to call from pool threads. */
    @FunctionalInterface
    public interface Generator<T> {
        T generate(int x, int z) throws Exception;
    }

    private final Generator<T> generator;
    private final ExecutorService pool;
    private final int capacity;

    /** Finished chunks awaiting consumption, eldest-first eviction. Guarded by itself. */
    private final LinkedHashMap<Long, T> cache;
    /** In-flight generations, for de-duplication. */
    private final ConcurrentHashMap<Long, CompletableFuture<T>> inFlight = new ConcurrentHashMap<>();

    private final AtomicLong requested = new AtomicLong();
    private final AtomicLong generated = new AtomicLong();
    private final AtomicLong hits = new AtomicLong();
    private final AtomicLong evicted = new AtomicLong();
    private final AtomicLong failures = new AtomicLong();
    private volatile boolean closed;

    public TerrainPrefetchPool(int threads, int capacity, Generator<T> generator) {
        if (threads < 1) {
            throw new IllegalArgumentException("threads must be >= 1");
        }
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be >= 1");
        }
        this.generator = generator;
        this.capacity = capacity;
        ThreadFactory factory = new ThreadFactory() {
            private final AtomicInteger seq = new AtomicInteger();

            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "SuperChunk-Prefetch-" + seq.incrementAndGet());
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            }
        };
        this.pool = Executors.newFixedThreadPool(threads, factory);
        this.cache = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, T> eldest) {
                if (size() > TerrainPrefetchPool.this.capacity) {
                    evicted.incrementAndGet();
                    return true;
                }
                return false;
            }
        };
    }

    /** Chunk key compatible with {@code ChunkPos.asLong(x, z)}. */
    public static long key(int x, int z) {
        return (long) x & 4294967295L | ((long) z & 4294967295L) << 32;
    }

    /**
     * Offsets of the square ring {@code [-radius, radius]^2} around a centre chunk,
     * ordered nearest-first (by squared distance, then x, then z) so the most likely
     * next chunks are generated first. Radius 0 yields just the centre.
     */
    public static List<int[]> ringOffsets(int radius) {
        List<int[]> offsets = new ArrayList<>();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                offsets.add(new int[]{dx, dz});
            }
        }
        offsets.sort(Comparator
                .comparingInt((int[] o) -> o[0] * o[0] + o[1] * o[1])
                .thenComparingInt(o -> o[0])
                .thenComparingInt(o -> o[1]));
        return offsets;
    }

    /**
     * Schedules generation for every not-yet-known chunk in the ring around
     * {@code (centerX, centerZ)}. Already cached, in-flight, or {@code known}
     * positions are skipped.
     */
    public void prefetch(int centerX, int centerZ, int radius, java.util.function.LongPredicate known) {
        if (closed) {
            return;
        }
        for (int[] offset : ringOffsets(radius)) {
            int x = centerX + offset[0];
            int z = centerZ + offset[1];
            long key = key(x, z);
            if (known != null && known.test(key)) {
                continue;
            }
            synchronized (cache) {
                if (cache.containsKey(key)) {
                    continue;
                }
            }
            schedule(x, z, key);
        }
    }

    private void schedule(int x, int z, long key) {
        requested.incrementAndGet();
        CompletableFuture<T> future = new CompletableFuture<>();
        if (inFlight.putIfAbsent(key, future) != null) {
            return; // another caller is already generating this chunk
        }
        try {
            pool.execute(() -> {
                try {
                    T chunk = generator.generate(x, z);
                    if (chunk == null) {
                        inFlight.remove(key, future);
                        future.complete(null);
                        return;
                    }
                    generated.incrementAndGet();
                    synchronized (cache) {
                        cache.put(key, chunk);
                    }
                    inFlight.remove(key, future);
                    future.complete(chunk);
                } catch (Throwable t) {
                    failures.incrementAndGet();
                    inFlight.remove(key, future);
                    future.completeExceptionally(t);
                    LOGGER.error("Prefetch generation failed for chunk {},{}", x, z, t);
                }
            });
        } catch (RuntimeException rejected) {
            inFlight.remove(key, future);
            future.completeExceptionally(rejected);
        }
    }

    /**
     * Takes a finished prefetched chunk out of the cache, if one is ready.
     * A chunk still being generated is <em>not</em> waited on — the caller falls back
     * to the vanilla synchronous path (and the in-flight copy is discarded via
     * {@link #invalidate} so a duplicate never lingers).
     */
    public Optional<T> poll(int x, int z) {
        long key = key(x, z);
        synchronized (cache) {
            T chunk = cache.remove(key);
            if (chunk != null) {
                hits.incrementAndGet();
                return Optional.of(chunk);
            }
        }
        return Optional.empty();
    }

    /** Drops any cached or in-flight result for the position (e.g. it was generated synchronously). */
    public void invalidate(int x, int z) {
        long key = key(x, z);
        synchronized (cache) {
            cache.remove(key);
        }
        inFlight.remove(key);
    }

    public boolean isInFlightOrCached(int x, int z) {
        long key = key(x, z);
        if (inFlight.containsKey(key)) {
            return true;
        }
        synchronized (cache) {
            return cache.containsKey(key);
        }
    }

    public int cachedCount() {
        synchronized (cache) {
            return cache.size();
        }
    }

    public long requested() {
        return requested.get();
    }

    public long generated() {
        return generated.get();
    }

    public long hits() {
        return hits.get();
    }

    public long evicted() {
        return evicted.get();
    }

    public long failures() {
        return failures.get();
    }

    @Override
    public void close() {
        closed = true;
        pool.shutdown();
        try {
            if (!pool.awaitTermination(5, TimeUnit.SECONDS)) {
                pool.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            pool.shutdownNow();
        }
        synchronized (cache) {
            cache.clear();
        }
        inFlight.clear();
    }
}
