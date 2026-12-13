package dev.superchunk.scheduler;

import dev.superchunk.SuperChunkDiag;
import dev.superchunk.pregen.PregenMemoryGate;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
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

    // Accumulating coalescing (q-superchunk-port-0074): when enabled
    // (batchGenerator present and coalesceThreshold >= 2), every fresh
    // position — including lone fresh1 arrivals, which q-0073 measured at
    // 790 vs 82 fresh>=2 events at radius1 — accumulates in pending instead
    // of dispatching immediately. A dispatcher flushes pending as ONE batch
    // when it reaches coalesceThreshold or the oldest entry has waited
    // coalesceDwellMs; a synchronous server request for a pending position
    // pulls out ONLY that position and generates it immediately on the
    // requesting thread (flushPendingFor, q-0075) — the rest of pending
    // keeps accumulating, so urgent demand never slices the queue into
    // small-K batches (q-0075 measured K median 2, K2x189 dominant, from
    // whole-pending urgent flushes). Only when pending has already
    // reached the threshold does an urgent request flush it as a batch.
    // Admission is capped: once
    // inFlight (which includes pending) reaches coalesceCap, new positions
    // are not scheduled and stay reschedulable by a later prefetch call.
    private final int coalesceThreshold;
    private final long coalesceDwellNanos;
    // Offset dwell (C-lite, q-superchunk-port-0086): opt-in experiment,
    // default OFF (uniform dwell, no flip). When enabled via
    // -Dsuperchunk.coalesce.offsetDwell=true, each pending entry gets its
    // own deadline from its discovery offset: corner discoveries
    // (distSq >= 2, lead >3000ms for 704/750 in q-0083) dwell 2x the base
    // dwell to earn K, edge/centre discoveries (distSq <= 1, the urgent
    // source) dwell base/4. The dispatcher flushes the whole pending
    // batch when the earliest deadline expires (EDF): in mixed batches
    // the edge deadline dominates (short cut), corner extension applies
    // to corner-only batches. Base threshold/dwell defaults unchanged.
    private final boolean offsetDwell;
    // Separation modes (q-superchunk-port-0088): offsetDwellMode=edge applies
    // only the edge/centre shortening, =corner only the corner extension.
    // Empty/other = both when offsetDwell is on. Default remains OFF.
    private final String offsetDwellMode;
    private final int coalesceCap;
    // Cap-drop negative cache (q-superchunk-port-0094, radius2-lite): a
    // position dropped at the admission cap is not re-registered by every
    // subsequent ring scan. q-0084 radius2 measured capDropped=199,202 and
    // fresh=200,008 from exactly that re-registration storm (boot cap
    // saturation, then every provideChunk ring re-tried the dropped
    // positions, paying known/cache judgement + leadDiscovered churn each
    // time under genLock). Dropped positions are suppressed for a short
    // TTL (default 300ms + up to 127ms deterministic per-key jitter so a
    // cohort dropped in one scan does not re-try in lockstep); after
    // expiry the next scan retries admission normally. First discovery is
    // still recorded before the drop, so lead classification is unchanged.
    private final long capDropNegativeNanos;
    private final ConcurrentHashMap<Long, Long> capDropNegativeUntil =
            new ConcurrentHashMap<>();
    private final AtomicLong capDropSuppressed = new AtomicLong();
    // Ring scan memo (q-superchunk-port-0102): prefetch is called on every
    // provideChunk RETURN and spawn preparation fires it ~10^8 times per gen
    // run against the same centres (q-0094 radius2: 108.1M calls x 25
    // offsets = 2,701M judgements on the server thread, GEN unfinished).
    // Re-scanning the same centre+radius within a short interval can only
    // discover positions freed by cap release / eviction / failure / unload,
    // all of which tolerate <= interval delay (cap-drop negative TTL is
    // 300ms). First scan of a centre, a radius change, and scans after the
    // interval always run. A centre whose last scan cap-dropped positions
    // bypasses the memo as soon as the cap has a free slot, preserving the
    // immediate re-admission contract above. invalidate() does not clear
    // the memo: the invalidated position is being generated synchronously
    // by vanilla (becomes known) and neighbours' discovery state is
    // unchanged; clearing would restore a full scan per vanilla generation.
    // Instance field: pools are per-provider (mixin WeakHashMap), so centre
    // keys cannot collide across dimensions. Concurrent callers may race
    // into a duplicate scan; inFlight dedup already covers that.
    private final long ringScanMinIntervalNanos;
    private final ConcurrentHashMap<Long, ScanMemo> ringScanMemo = new ConcurrentHashMap<>();
    private volatile java.util.function.LongSupplier nanoClock = System::nanoTime;

    private static final class ScanMemo {
        final long scanNanos;
        final int radius;
        final boolean capDropped;

        ScanMemo(long scanNanos, int radius, boolean capDropped) {
            this.scanNanos = scanNanos;
            this.radius = radius;
            this.capDropped = capDropped;
        }
    }

    /** Test seam: deterministic clock for the ring scan memo. */
    void setNanoClockForTest(java.util.function.LongSupplier clock) {
        this.nanoClock = clock;
    }
    private final int coalesceBatchLimit;
    private final ScheduledExecutorService dispatcher;

    private static final class PendingEntry<T> {
        final int[] pos;
        final CompletableFuture<T> future;
        final long enqueuedNanos;
        final long deadlineNanos;

        PendingEntry(int[] pos, CompletableFuture<T> future, long enqueuedNanos,
                     long deadlineNanos) {
            this.pos = pos;
            this.future = future;
            this.enqueuedNanos = enqueuedNanos;
            this.deadlineNanos = deadlineNanos;
        }
    }

    /** Accumulated positions awaiting a coalesced flush. Guarded by itself. */
    private final LinkedHashMap<Long, PendingEntry<T>> pending = new LinkedHashMap<>();
    private final AtomicLong coalesceFlushes = new AtomicLong();
    private final AtomicLong coalesceChunks = new AtomicLong();
    private final AtomicLong coalesceDroppedCap = new AtomicLong();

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
        this(threads, capacity, generator, batchGenerator, 0, 0, Integer.MAX_VALUE, 32);
    }

    public TerrainPrefetchPool(int threads, int capacity, Generator<T> generator,
                               BatchGenerator<T> batchGenerator,
                               int coalesceThreshold, int coalesceDwellMs,
                               int coalesceCap, int coalesceBatchLimit) {
        if (threads < 1) {
            throw new IllegalArgumentException("threads must be >= 1");
        }
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be >= 1");
        }
        this.generator = generator;
        this.batchGenerator = batchGenerator;
        this.capacity = capacity;
        this.coalesceThreshold = coalesceThreshold;
        this.coalesceDwellNanos = Math.max(0, coalesceDwellMs) * 1_000_000L;
        this.offsetDwellMode = System.getProperty("superchunk.coalesce.offsetDwellMode", "");
        this.offsetDwell = Boolean.getBoolean("superchunk.coalesce.offsetDwell")
                || "edge".equals(offsetDwellMode) || "corner".equals(offsetDwellMode);
        this.coalesceCap = Math.max(1, coalesceCap);
        this.capDropNegativeNanos = Math.max(0L,
                Long.getLong("superchunk.coalesce.capDropNegativeMs", 300L)) * 1_000_000L;
        this.ringScanMinIntervalNanos = Math.max(0L,
                Long.getLong("superchunk.prefetch.ringScanMinIntervalMs", 100L)) * 1_000_000L;
        this.coalesceBatchLimit = Math.max(1, coalesceBatchLimit);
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
                    SuperChunkDiag.leadEvicted(eldest.getKey());
                    return true;
                }
                return false;
            }
        };
        if (coalescingEnabled()) {
            dispatcher = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "SuperChunk-Coalesce-Dispatcher");
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            });
            dispatcher.scheduleWithFixedDelay(this::dispatchDwellExpired,
                    5, 5, TimeUnit.MILLISECONDS);
        } else {
            dispatcher = null;
        }
    }

    /**
     * Per-entry dwell deadline offset (C-lite, q-superchunk-port-0085/0086).
     * Design fixed from the q-0083 lead distribution at base dwell 1200ms:
     * corner discoveries (distSq &gt;= 2; lead &gt;3000ms for 704/750) dwell
     * 2x base = 2400ms, still 600ms short of the measured lead floor, to earn
     * K; edge/centre discoveries (distSq &lt;= 1; the urgent source, 23/79
     * with lead &lt;100ms that no dwell can save) dwell base/4 = 300ms so
     * they cut mixed batches short instead of holding corners hostage.
     * Disabled (default) returns the uniform base dwell unchanged.
     */
    static long dwellNanosFor(long baseDwellNanos, boolean offsetDwell, int distSq) {
        return dwellNanosFor(baseDwellNanos, offsetDwell, "", distSq);
    }

    static long dwellNanosFor(long baseDwellNanos, boolean offsetDwell,
                              String offsetDwellMode, int distSq) {
        if (!offsetDwell) {
            return baseDwellNanos;
        }
        if (distSq >= 2) {
            return "edge".equals(offsetDwellMode) ? baseDwellNanos : baseDwellNanos * 2;
        }
        return "corner".equals(offsetDwellMode) ? baseDwellNanos : baseDwellNanos / 4;
    }

    private boolean coalescingEnabled() {
        return batchGenerator != null && coalesceThreshold >= 2;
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
    /** Cached ring offsets per radius (q-superchunk-port-0084): prefetch runs on
     *  every provideChunk, so regenerating + sorting per call is pure overhead,
     *  and radius 2 would pay it on 25 offsets instead of 9. Lists are
     *  unmodifiable; callers must not mutate the offset arrays (prefetch and
     *  tests only read them). */
    private static final ConcurrentHashMap<Integer, List<int[]>> RING_OFFSETS_CACHE =
            new ConcurrentHashMap<>();

    public static List<int[]> ringOffsets(int radius) {
        return RING_OFFSETS_CACHE.computeIfAbsent(radius, r -> {
            List<int[]> offsets = new ArrayList<>();
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    offsets.add(new int[]{dx, dz});
                }
            }
            offsets.sort(Comparator
                    .comparingInt((int[] o) -> o[0] * o[0] + o[1] * o[1])
                    .thenComparingInt(o -> o[0])
                    .thenComparingInt(o -> o[1]));
            return Collections.unmodifiableList(offsets);
        });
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
        long now = nanoClock.getAsLong();
        long centerKey = key(centerX, centerZ);
        if (ringScanMinIntervalNanos > 0) {
            ScanMemo memo = ringScanMemo.get(centerKey);
            if (memo != null && memo.radius == radius
                    && now - memo.scanNanos < ringScanMinIntervalNanos
                    && !(memo.capDropped
                            && !(coalescingEnabled() && inFlight.size() >= coalesceCap))) {
                SuperChunkDiag.recordRingSkipped();
                return;
            }
        }
        List<int[]> fresh = new ArrayList<>();
        int ringTotal = 0, ringKnown = 0, ringCached = 0, ringInFlight = 0, ringNegative = 0;
        // Negative suppression only while the cap is actually full: once a
        // slot opens (flush/extraction/completion) a dropped position must
        // be re-admissible immediately, not after the TTL (existing
        // admission contract). Computed once per scan; admissions during
        // the scan that refill the cap simply re-drop + refresh the entry.
        boolean capFull = coalescingEnabled() && inFlight.size() >= coalesceCap;
        // Judgement order (q-0094): cheapest, most-discriminating first.
        // Negative (cap-dropped, TTL) and in-flight positions skip the
        // known predicate (loadedChunks + on-disk check) and the cache
        // lock entirely; known is only paid for true candidates. In-flight
        // positions are no longer added to fresh: registration dropped
        // them anyway in all three forms (coalescing skip, register()
        // null, scheduleBatch shrink), so fresh is now exactly the
        // newly-discovered set and the batch >=2 test counts true fresh.
        for (int[] offset : ringOffsets(radius)) {
            ringTotal++;
            int x = centerX + offset[0];
            int z = centerZ + offset[1];
            long key = key(x, z);
            Long negativeUntil = capDropNegativeUntil.get(key);
            if (negativeUntil != null) {
                if (capFull && now < negativeUntil) {
                    ringNegative++;
                    capDropSuppressed.incrementAndGet();
                    continue;
                }
                capDropNegativeUntil.remove(key, negativeUntil);
            }
            if (inFlight.containsKey(key)) {
                ringInFlight++;
                continue;
            }
            synchronized (cache) {
                if (cache.containsKey(key)) {
                    ringCached++;
                    continue;
                }
            }
            if (known != null && known.test(key)) {
                ringKnown++;
                continue;
            }
            // Only true first discovery (q-0083): in-flight and
            // cap-dropped positions re-enter this loop on every
            // provideChunk ring scan and must not re-record discovery.
            SuperChunkDiag.leadDiscovered(key, offset[0] * offset[0] + offset[1] * offset[1]);
            fresh.add(new int[]{x, z, offset[0] * offset[0] + offset[1] * offset[1]});
        }
        SuperChunkDiag.recordRing(ringTotal, ringKnown, ringCached, ringInFlight,
                fresh.size(), ringNegative);
        // Coalescing form (q-0074): accumulate every fresh position,
        // including a lone one, until threshold/dwell/urgent flush.
        int capDropped = 0;
        if (coalescingEnabled()) {
            capDropped = enqueueCoalesced(fresh);
        } else if (batchGenerator != null && fresh.size() >= 2) {
            // Batch form (design q-0035 §1.3-A/§1.4): with a batch generator
            // and at least two fresh positions, the whole list goes to the
            // pool as ONE task. A single fresh position falls back to the
            // per-position path.
            scheduleBatch(fresh);
        } else {
            for (int[] pos : fresh) {
                schedule(pos[0], pos[1], key(pos[0], pos[1]));
            }
        }
        // Stamp only after a completed scan+dispatch: a scan that threw
        // must not memo-suppress the retry.
        if (ringScanMinIntervalNanos > 0) {
            ringScanMemo.put(centerKey, new ScanMemo(now, radius, capDropped > 0));
            if (ringScanMemo.size() > 8192) {
                ringScanMemo.entrySet().removeIf(
                        e -> now - e.getValue().scanNanos >= ringScanMinIntervalNanos);
            }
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
        // q-superchunk-port-0248: heap-pressure gate (upstream hooks Chunky's
        // GenerationTask before its semaphore acquire; 1.12.2 has no Chunky,
        // so prefetch generation entry points consult the gate instead).
        PregenMemoryGate.await();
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
            // Failure retry must not wait out the ring scan memo (q-0102):
            // failures are rare, clearing the memo is cheap.
            ringScanMemo.clear();
            inFlight.remove(key, future);
            future.completeExceptionally(t);
            LOGGER.error("Prefetch generation failed for chunk {},{}", x, z, t);
        }
    }

    /** Registers fresh positions into pending; flushes at threshold. */
    private int enqueueCoalesced(List<int[]> fresh) {
        boolean shouldFlush;
        int dropped = 0;
        synchronized (pending) {
            for (int[] pos : fresh) {
                long key = key(pos[0], pos[1]);
                if (inFlight.containsKey(key)) {
                    continue;
                }
                if (inFlight.size() >= coalesceCap) {
                    // inFlight includes pending: admission cap reached.
                    // Leave the position unscheduled and negative-cache it
                    // (q-0094) so following ring scans do not re-register
                    // it until the TTL expires; then admission is retried.
                    dropped++;
                    coalesceDroppedCap.incrementAndGet();
                    SuperChunkDiag.leadCapDropped();
                    if (capDropNegativeNanos > 0) {
                        long jitterMs = (key ^ (key >>> 32)) & 127L;
                        capDropNegativeUntil.put(key, System.nanoTime()
                                + capDropNegativeNanos + jitterMs * 1_000_000L);
                        if (capDropNegativeUntil.size() > 8192) {
                            long purgeNow = System.nanoTime();
                            capDropNegativeUntil.entrySet()
                                    .removeIf(e -> purgeNow >= e.getValue());
                        }
                    }
                    continue;
                }
                CompletableFuture<T> future = register(key);
                if (future == null) {
                    continue;
                }
                capDropNegativeUntil.remove(key);
                long now = System.nanoTime();
                int distSq = pos.length > 2 ? pos[2] : 1;
                long dwell = dwellNanosFor(coalesceDwellNanos, offsetDwell, offsetDwellMode, distSq);
                pending.put(key, new PendingEntry<>(pos, future, now, now + dwell));
                SuperChunkDiag.leadEnqueued(key);
            }
            shouldFlush = pending.size() >= coalesceThreshold;
        }
        if (shouldFlush) {
            flushCoalescedAsync("threshold");
        }
        return dropped;
    }

    private void dispatchDwellExpired() {
        if (closed) {
            return;
        }
        synchronized (pending) {
            if (pending.isEmpty()) {
                return;
            }
            long now = System.nanoTime();
            boolean expired = false;
            for (PendingEntry<T> e : pending.values()) {
                if (now >= e.deadlineNanos) {
                    expired = true;
                    break;
                }
            }
            if (!expired) {
                return;
            }
        }
        flushCoalescedAsync("dwell");
    }

    /** Drains up to coalesceBatchLimit oldest pending entries. Caller syncs on pending. */
    private List<Map.Entry<Long, PendingEntry<T>>> drainPendingLocked(Long mustInclude) {
        List<Map.Entry<Long, PendingEntry<T>>> drained = new ArrayList<>();
        java.util.Iterator<Map.Entry<Long, PendingEntry<T>>> it = pending.entrySet().iterator();
        while (it.hasNext() && drained.size() < coalesceBatchLimit) {
            drained.add(it.next());
            it.remove();
        }
        if (mustInclude != null
                && drained.stream().noneMatch(e -> e.getKey().equals(mustInclude))) {
            PendingEntry<T> entry = pending.remove(mustInclude);
            if (entry != null) {
                if (drained.size() >= coalesceBatchLimit) {
                    Map.Entry<Long, PendingEntry<T>> last = drained.remove(drained.size() - 1);
                    // Restore the evicted entry at the head: rebuild order.
                    LinkedHashMap<Long, PendingEntry<T>> restored = new LinkedHashMap<>();
                    restored.put(last.getKey(), last.getValue());
                    restored.putAll(pending);
                    pending.clear();
                    pending.putAll(restored);
                }
                drained.add(new java.util.AbstractMap.SimpleEntry<>(mustInclude, entry));
            }
        }
        return drained;
    }

    private void runCoalesced(List<Map.Entry<Long, PendingEntry<T>>> drained, String trigger) {
        if (drained.isEmpty()) {
            return;
        }
        coalesceFlushes.incrementAndGet();
        coalesceChunks.addAndGet(drained.size());
        if (SuperChunkDiag.ENABLED) {
            long oldestWaitMs = (System.nanoTime() - drained.get(0).getValue().enqueuedNanos) / 1_000_000L;
            SuperChunkDiag.LOGGER.info("coalesce trigger={} K={} oldestWait_ms={} pendingAfter={} thread={}",
                    trigger, drained.size(), oldestWaitMs, pendingCount(),
                    Thread.currentThread().getName());
        }
        int triggerCode = "threshold".equals(trigger) ? 0 : "dwell".equals(trigger) ? 1 : 3;
        for (Map.Entry<Long, PendingEntry<T>> e : drained) {
            SuperChunkDiag.leadFlushed(e.getKey(), triggerCode);
        }
        List<int[]> positions = new ArrayList<>(drained.size());
        List<Long> keys = new ArrayList<>(drained.size());
        List<CompletableFuture<T>> futures = new ArrayList<>(drained.size());
        for (Map.Entry<Long, PendingEntry<T>> e : drained) {
            positions.add(e.getValue().pos);
            keys.add(e.getKey());
            futures.add(e.getValue().future);
        }
        runBatch(positions, keys, futures);
    }

    private void flushCoalescedAsync(String trigger) {
        List<Map.Entry<Long, PendingEntry<T>>> drained;
        synchronized (pending) {
            drained = drainPendingLocked(null);
        }
        if (drained.isEmpty()) {
            return;
        }
        try {
            pool.execute(() -> runCoalesced(drained, trigger));
        } catch (RuntimeException rejected) {
            for (Map.Entry<Long, PendingEntry<T>> e : drained) {
                inFlight.remove(e.getKey(), e.getValue().future);
                e.getValue().future.completeExceptionally(rejected);
            }
        }
    }

    /**
     * Priority pull-out for a synchronous server request (q-0074, narrowed
     * by q-0075): if {@code (x, z)} is accumulated in pending, generate
     * <em>only that position</em> immediately on the calling thread (the
     * per-position generator path — the same synchronous cost vanilla
     * would pay for this chunk anyway) and leave the rest of pending
     * accumulating toward the threshold. Flushing the whole queue here
     * sliced batches to K median 2 (q-0075 radius1 leg), so the fixed
     * batch cost B never amortised. The one exception: when pending has
     * already reached {@code coalesceThreshold} (e.g. a remainder above
     * the batch limit), flush it as one batch including the requested
     * position — that batch is already full-size, so nothing is lost.
     * The caller is expected to hold whatever generation lock the
     * generators need (the mixin wiring holds the per-generator genLock,
     * which is reentrant), so the requested chunk is in the cache when
     * this returns. Returns false when the position is not pending
     * (already dispatched, cached, or unknown).
     */
    public boolean flushPendingFor(int x, int z) {
        if (!coalescingEnabled() || closed) {
            return false;
        }
        long key = key(x, z);
        List<Map.Entry<Long, PendingEntry<T>>> drained = null;
        PendingEntry<T> single = null;
        long demandNanos = System.nanoTime();
        int pendingAtUrgent;
        long oldestAgeMs;
        synchronized (pending) {
            if (!pending.containsKey(key)) {
                return false;
            }
            pendingAtUrgent = pending.size();
            oldestAgeMs = (demandNanos
                    - pending.values().iterator().next().enqueuedNanos) / 1_000_000L;
            if (pending.size() >= coalesceThreshold) {
                drained = drainPendingLocked(key);
            } else {
                single = pending.remove(key);
            }
        }
        if (drained != null) {
            runCoalesced(drained, "urgent");
            SuperChunkDiag.leadDemandAt(key, 2, pendingAtUrgent, oldestAgeMs, demandNanos);
        } else {
            SuperChunkDiag.leadFlushed(key, 2);
            SuperChunkDiag.leadDemandAt(key, 1, pendingAtUrgent, oldestAgeMs, demandNanos);
            if (SuperChunkDiag.ENABLED) {
                SuperChunkDiag.LOGGER.info(
                        "coalesce trigger=urgent-single K=1 pendingAfter={} thread={}",
                        pendingCount(), Thread.currentThread().getName());
            }
            runSingle(x, z, key, single.future);
        }
        return true;
    }

    public int pendingCount() {
        synchronized (pending) {
            return pending.size();
        }
    }

    public long coalesceFlushes() {
        return coalesceFlushes.get();
    }

    public long coalesceChunks() {
        return coalesceChunks.get();
    }

    public long coalesceDroppedCap() {
        return coalesceDroppedCap.get();
    }

    /** Ring-scan positions suppressed by the cap-drop negative cache (q-0094). */
    public long capDropSuppressed() {
        return capDropSuppressed.get();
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
        // q-superchunk-port-0248: see runSingle — one gate check per batch.
        PregenMemoryGate.await();
        Map<Long, T> results;
        try {
            results = batchGenerator.generate(positions);
        } catch (Throwable t) {
            ringScanMemo.clear(); // failure retry bypasses the memo (q-0102)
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
        capDropNegativeUntil.remove(key);
        synchronized (cache) {
            cache.remove(key);
        }
        synchronized (pending) {
            pending.remove(key);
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
        if (dispatcher != null) {
            dispatcher.shutdownNow();
        }
        synchronized (pending) {
            pending.clear();
        }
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
        capDropNegativeUntil.clear();
    }
}
