package dev.superchunk.scheduler;

import dev.superchunk.SuperChunkDiag;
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

    /**
     * Generates many chunks in one call (design q-0035 §1.3-A). Receives the newly
     * scheduled positions as {@code int[]{x, z}} entries and returns the produced
     * chunks keyed by {@link #key(int, int)}. Positions missing from the returned map
     * (or mapped to {@code null}) are treated as "no result" for that position only —
     * the remaining positions still complete normally. Implementations must be safe
     * to call from pool threads.
     */
    @FunctionalInterface
    public interface BatchGenerator<T> {
        Map<Long, T> generate(List<int[]> positions) throws Exception;
    }

    private final Generator<T> generator;
    private final BatchGenerator<T> batchGenerator;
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
        this(threads, capacity, generator, null);
    }

    public TerrainPrefetchPool(int threads, int capacity, Generator<T> generator,
                               BatchGenerator<T> batchGenerator) {
        if (threads < 1) {
            throw new IllegalArgumentException("threads must be >= 1");
        }
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be >= 1");
        }
        this.generator = generator;
        this.batchGenerator = batchGenerator;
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
        List<int[]> fresh = new ArrayList<>();
        int ringTotal = 0, ringKnown = 0, ringCached = 0, ringInFlight = 0;
        for (int[] offset : ringOffsets(radius)) {
            ringTotal++;
            int x = centerX + offset[0];
            int z = centerZ + offset[1];
            long key = key(x, z);
            if (known != null && known.test(key)) {
                ringKnown++;
                continue;
            }
            synchronized (cache) {
                if (cache.containsKey(key)) {
                    ringCached++;
                    continue;
                }
            }
            if (inFlight.containsKey(key)) {
                ringInFlight++;
            }
            fresh.add(new int[]{x, z});
        }
        if (SuperChunkDiag.ENABLED) {
            // fresh= excludes in-flight duplicates registration will drop, so
            // the column is the true newly-discovered histogram (q-0073).
            SuperChunkDiag.LOGGER.info(
                    "ring radius={} total={} known={} cached={} inFlight={} fresh={} thread={}",
                    radius, ringTotal, ringKnown, ringCached, ringInFlight,
                    fresh.size() - ringInFlight, Thread.currentThread().getName());
        }
        // Batch form (design q-0035 §1.3-A/§1.4): with a batch generator and at
        // least two fresh positions, the whole list goes to the pool as ONE task.
        // A single fresh position falls back to the per-position path.
        if (batchGenerator != null && fresh.size() >= 2) {
            scheduleBatch(fresh);
            return;
        }
        for (int[] pos : fresh) {
            schedule(pos[0], pos[1], key(pos[0], pos[1]));
        }
    }

    /** Registers {@code key} in-flight; returns the new future, or null if already in flight. */
    private CompletableFuture<T> register(long key) {
        requested.incrementAndGet();
        CompletableFuture<T> future = new CompletableFuture<>();
        if (inFlight.putIfAbsent(key, future) != null) {
            return null; // another caller is already generating this chunk
        }
        return future;
    }

    private void schedule(int x, int z, long key) {
        CompletableFuture<T> future = register(key);
        if (future == null) {
            return;
        }
        try {
            pool.execute(() -> runSingle(x, z, key, future));
        } catch (RuntimeException rejected) {
            inFlight.remove(key, future);
            future.completeExceptionally(rejected);
        }
    }

    private void runSingle(int x, int z, long key, CompletableFuture<T> future) {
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
    }

    /**
     * Submits all freshly registered positions as a single batch task. In-flight
     * registration, cache storage and future completion stay per-position: a
     * position whose entry was invalidated (or superseded) while the batch ran is
     * dropped instead of cached, and positions missing from the batch result
     * complete with no result so a later {@code prefetch} can reschedule them.
     */
    private void scheduleBatch(List<int[]> positions) {
        List<int[]> batchPositions = new ArrayList<>();
        List<Long> batchKeys = new ArrayList<>();
        List<CompletableFuture<T>> batchFutures = new ArrayList<>();
        for (int[] pos : positions) {
            long key = key(pos[0], pos[1]);
            CompletableFuture<T> future = register(key);
            if (future == null) {
                continue;
            }
            batchPositions.add(pos);
            batchKeys.add(key);
            batchFutures.add(future);
        }
        if (batchPositions.isEmpty()) {
            return;
        }
        if (batchPositions.size() == 1) {
            // Registration races shrank the batch to one position: per-position path.
            int[] pos = batchPositions.get(0);
            try {
                pool.execute(() -> runSingle(pos[0], pos[1], batchKeys.get(0), batchFutures.get(0)));
            } catch (RuntimeException rejected) {
                inFlight.remove(batchKeys.get(0), batchFutures.get(0));
                batchFutures.get(0).completeExceptionally(rejected);
            }
            return;
        }
        try {
            pool.execute(() -> runBatch(batchPositions, batchKeys, batchFutures));
        } catch (RuntimeException rejected) {
            for (int i = 0; i < batchKeys.size(); i++) {
                inFlight.remove(batchKeys.get(i), batchFutures.get(i));
                batchFutures.get(i).completeExceptionally(rejected);
            }
        }
    }

    private void runBatch(List<int[]> positions, List<Long> keys, List<CompletableFuture<T>> futures) {
        Map<Long, T> results;
        try {
            results = batchGenerator.generate(positions);
        } catch (Throwable t) {
            for (int i = 0; i < keys.size(); i++) {
                failures.incrementAndGet();
                inFlight.remove(keys.get(i), futures.get(i));
                futures.get(i).completeExceptionally(t);
            }
            LOGGER.error("Prefetch batch generation failed for {} chunks", keys.size(), t);
            return;
        }
        for (int i = 0; i < keys.size(); i++) {
            long key = keys.get(i);
            CompletableFuture<T> future = futures.get(i);
            T chunk = results != null ? results.get(key) : null;
            // Only cache if this exact registration is still the in-flight one:
            // an invalidate() (or a newer registration) during the batch wins.
            boolean stillRegistered = inFlight.remove(key, future);
            if (chunk != null && stillRegistered) {
                generated.incrementAndGet();
                synchronized (cache) {
                    cache.put(key, chunk);
                }
            }
            future.complete(chunk);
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
