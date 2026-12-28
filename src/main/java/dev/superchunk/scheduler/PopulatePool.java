package dev.superchunk.scheduler;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import dev.superchunk.com.ishland.c2me.base.common.GlobalExecutors;

/**
 * Populate (decoration) pool — Phase 1 transcription of the upstream
 * SuperChunk/C2ME chunk-system behaviour "run populate on worker threads,
 * join it when the consuming side actually needs the chunk" onto the
 * 1.12.2 prefetch wiring (q-0243).
 *
 * <p>Shape follows {@link TerrainPrefetchPool}: bounded fixed executor with
 * daemon threads, position keys are {@code ChunkPos.asLong} values
 * ({@link TerrainPrefetchPool#key(int, int)}), callers {@code submit} work
 * ahead of demand and {@code join}/{@code joinAll} at the point of use.
 * The pool itself is Minecraft-free: the actual populate call is supplied
 * as a {@link PopulateTask} callback by the mixin wiring, which also owns
 * the per-generator lock discipline (see {@code ChunkProviderServerMixin}).
 *
 * <p><b>De-duplication.</b> At most one tracked entry exists per key:
 * concurrent or repeated {@link #submit} calls for a key whose entry is
 * still tracked return the existing future instead of scheduling a second
 * run. An entry is dropped from the map when it is joined, forgotten, or
 * once the task has completed and a later submit prunes it — re-submitting
 * after completion is therefore possible at this layer, and the caller
 * side guard (the chunk's own populated flag, re-checked inside the task)
 * is what makes a re-run a no-op. See the mixin wiring.
 *
 * <p><b>Held submissions</b> ({@link #submitHeld}). The plain form above
 * churns on frontier chunks: a chunk whose populate ran but which still
 * does not report itself populated (its light flag is set by a later
 * stage) is re-submitted by every neighbour scan, and each re-submit is a
 * full task execution (measured ~75M no-op executions over a 280 s
 * session before this fix). A held entry therefore stays tracked after
 * its task completes — across joins and later submits — until the
 * caller-supplied release check says the key is settled (the chunk
 * reports populated, or the tracked chunk object was replaced). Only
 * then may a later submit schedule a fresh run. Held entries are dropped
 * on {@link #forget}, on release, or when the pool closes; the caller's
 * release check is consulted on submit/join only, so a key that is never
 * touched again keeps one small entry until pool close (the registry
 * closes pools on world unload).
 *
 * <p><b>Join from a worker thread (work helping).</b> Populate of a chunk
 * internally provides its 3x3 neighbours, so a pool worker may join a
 * neighbour entry submitted by another (or the same) call. A plain
 * blocking join there can exhaust the pool and deadlock (every worker
 * blocked on a queued entry). {@link #join} therefore helps: while the
 * awaited entry is not done, a worker thread runs not-yet-started entries
 * inline. Entries whose task has already started run on their own thread
 * and make progress independently; the dependency graph here is acyclic
 * (a chunk never joins back to an ancestor that is providing it, because
 * that ancestor is already in {@code loadedChunks} and its provideChunk
 * returns before any submit), so helping always terminates.
 *
 * <p><b>Failures.</b> A throwing task is recorded (counter + log) and its
 * future completed exceptionally; {@code join} rethrows the cause to the
 * joining side (runtime exceptions and errors as-is, anything else wrapped
 * in {@link java.util.concurrent.CompletionException}), mirroring vanilla
 * where a synchronous {@code populate} failure propagates out of
 * {@code provideChunk}.
 */
public final class PopulatePool implements AutoCloseable {

    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-Populate");

    /** One populate run. Implementations must be safe to call from pool threads. */
    @FunctionalInterface
    public interface PopulateTask {
        void run() throws Exception;
    }

    private static final class Entry {
        final long key;
        final PopulateTask task;
        final CompletableFuture<Void> future = new CompletableFuture<>();
        final AtomicBoolean started = new AtomicBoolean();
        /** Non-null for held entries: while this returns false the entry
         *  stays tracked after completion (see class javadoc). */
        final java.util.function.BooleanSupplier holdRelease;

        Entry(long key, PopulateTask task) {
            this(key, task, null);
        }

        Entry(long key, PopulateTask task, java.util.function.BooleanSupplier holdRelease) {
            this.key = key;
            this.task = task;
            this.holdRelease = holdRelease;
        }

        boolean holdActive() {
            return holdRelease != null && !holdRelease.getAsBoolean();
        }
    }

    private final ExecutorService pool;
    private final ConcurrentHashMap<Long, Entry> entries = new ConcurrentHashMap<>();
    // Depth counter, not a boolean: a helping join can run a task inline
    // inside another task on the same thread, and an inner run must not
    // clear the outer run's mark on exit.
    private final ThreadLocal<int[]> workerMark = ThreadLocal.withInitial(() -> new int[1]);

    private final AtomicLong submitted = new AtomicLong();
    private final AtomicLong completed = new AtomicLong();
    private final AtomicLong failures = new AtomicLong();
    private final AtomicLong duplicates = new AtomicLong();
    private volatile boolean closed;

    public PopulatePool(int threads) {
        if (threads < 1) {
            throw new IllegalArgumentException("threads must be >= 1");
        }
        // Created through the GlobalExecutors authority (sized by
        // worldgen.populateThreads at the registry call site); this
        // per-provider pool keeps its own close() semantics.
        this.pool = GlobalExecutors.createPool(threads, "SuperChunk-Populate-");
    }

    /**
     * Schedules {@code task} for {@code key} unless an entry for that key is
     * already tracked, in which case the existing future is returned and
     * {@code task} is discarded. Completed entries left over from a previous
     * run are pruned first, so a key can be scheduled again after its
     * previous populate finished (the caller's populated-flag guard keeps
     * that re-run harmless).
     */
    public CompletableFuture<Void> submit(long key, PopulateTask task) {
        Entry entry;
        for (;;) {
            entry = new Entry(key, task);
            Entry existing = entries.putIfAbsent(key, entry);
            if (existing == null) {
                break;
            }
            if (!existing.future.isDone() || existing.holdActive()) {
                duplicates.incrementAndGet();
                return existing.future;
            }
            // Previous run already finished: replace it and schedule fresh.
            // On a lost race (a third caller replaced/removed first) loop
            // around and re-read the map rather than trusting a stale get().
            if (entries.replace(key, existing, entry)) {
                break;
            }
        }
        schedule(entry);
        return entry.future;
    }

    /**
     * Like {@link #submit}, except the entry is <i>held</i>: after its task
     * completes it stays tracked — joins and later submits keep returning
     * the same future without scheduling a new run — until
     * {@code holdRelease} reports the key settled. The release check is
     * consulted on submit and on join; once it reports true, the next
     * submit replaces the entry and schedules fresh (the caller's own
     * guards decide whether that fresh run is still needed). This is the
     * dedup form for callers that re-scan the same keys continuously
     * (frontier chunks), where the plain form re-executes a no-op task on
     * every scan.
     */
    public CompletableFuture<Void> submitHeld(long key, PopulateTask task,
                                              java.util.function.BooleanSupplier holdRelease) {
        for (;;) {
            Entry existing = entries.get(key);
            if (existing != null) {
                if (!existing.future.isDone() || existing.holdActive()) {
                    duplicates.incrementAndGet();
                    return existing.future;
                }
                // Completed and (not held, or the hold has released):
                // replace it and schedule fresh.
                Entry entry = new Entry(key, task, holdRelease);
                if (entries.replace(key, existing, entry)) {
                    schedule(entry);
                    return entry.future;
                }
                continue; // lost a race; re-read
            }
            Entry entry = new Entry(key, task, holdRelease);
            if (entries.putIfAbsent(key, entry) == null) {
                schedule(entry);
                return entry.future;
            }
        }
    }

    private void schedule(Entry entry) {
        submitted.incrementAndGet();
        if (closed) {
            entries.remove(entry.key, entry);
            entry.future.completeExceptionally(
                    new RejectedExecutionException("SuperChunk-Populate pool is closed"));
            failures.incrementAndGet();
            return;
        }
        try {
            pool.execute(() -> runEntry(entry));
        } catch (RuntimeException rejected) {
            entries.remove(entry.key, entry);
            failures.incrementAndGet();
            entry.future.completeExceptionally(rejected);
        }
    }

    /** Runs the entry's task exactly once; later calls (worker-helping joins) are no-ops. */
    private void runEntry(Entry entry) {
        if (!entry.started.compareAndSet(false, true)) {
            return;
        }
        workerMark.get()[0]++;
        try {
            entry.task.run();
            completed.incrementAndGet();
            entry.future.complete(null);
        } catch (Throwable t) {
            failures.incrementAndGet();
            entry.future.completeExceptionally(t);
            LOGGER.error("Populate failed for chunk key {}", entry.key, t);
        } finally {
            if (--workerMark.get()[0] == 0) {
                workerMark.remove();
            }
        }
    }

    /** True when called from one of this pool's worker threads (including help-run tasks). */
    public boolean isWorkerThread() {
        int[] depth = workerMark.get();
        return depth != null && depth[0] > 0;
    }

    /**
     * Waits for the entry tracked at {@code key} (no-op when none is tracked)
     * and drops the entry afterwards — except a held entry whose hold is
     * still active, which stays tracked (see {@link #submitHeld}). On a
     * worker thread this helps run queued entries instead of blocking (see
     * class javadoc). A failed task rethrows its cause here.
     */
    public void join(long key) {
        Entry entry = entries.get(key);
        if (entry == null) {
            return;
        }
        try {
            await(entry);
        } finally {
            if (!entry.holdActive()) {
                entries.remove(key, entry);
            }
        }
    }

    /**
     * Joins every key in order; a failure does not skip the remaining keys —
     * the first failure is rethrown after all joins have been attempted.
     */
    public void joinAll(Collection<Long> keys) {
        Throwable firstFailure = null;
        for (Long key : keys) {
            try {
                join(key);
            } catch (Throwable t) {
                if (firstFailure == null) {
                    firstFailure = t;
                }
            }
        }
        if (firstFailure != null) {
            rethrow(firstFailure);
        }
    }

    /**
     * Runs {@code tasks} in deterministic colour waves
     * (q-superchunk-port-0447): tasks are grouped by
     * {@link ColorWaveScheduler} colour for {@code mode}; each wave is
     * submitted through the normal {@link #submit} path (so de-duplication
     * and failure recording apply unchanged) and fully joined before the
     * next wave starts. Same-colour chunks have disjoint populate write
     * sets, so intra-wave parallelism cannot race, and the fixed wave
     * order makes the result independent of submission order — the
     * property the free-running submit path does not have. A failure in
     * one wave does not skip later waves; the first failure is rethrown
     * after all waves have run (mirroring {@link #joinAll}).
     */
    public void runWaveOrdered(Map<Long, PopulateTask> tasks, ColorWaveScheduler.Mode mode) {
        runWaveOrdered(tasks, mode, null);
    }

    /**
     * Held form of {@link #runWaveOrdered(Map, ColorWaveScheduler.Mode)}
     * (q-superchunk-port-0449): each key is submitted through
     * {@link #submitHeld} with the hold-release supplier produced by
     * {@code holdReleaseFactory} for that key, so the frontier re-scan
     * protection of the legacy consumption path (see {@link #submitHeld})
     * survives the switch to wave-ordered consumption — a later wave run
     * that re-offers an unsettled key coalesces onto the held entry
     * instead of re-executing a no-op populate. Keys whose entry is
     * already tracked (e.g. submitted held by an earlier call) keep their
     * original entry and hold; the factory is only consulted for keys
     * this call actually schedules.
     */
    public void runWaveOrderedHeld(Map<Long, PopulateTask> tasks, ColorWaveScheduler.Mode mode,
                                   java.util.function.Function<Long, java.util.function.BooleanSupplier> holdReleaseFactory) {
        runWaveOrdered(tasks, mode, holdReleaseFactory);
    }

    private void runWaveOrdered(Map<Long, PopulateTask> tasks, ColorWaveScheduler.Mode mode,
                                java.util.function.Function<Long, java.util.function.BooleanSupplier> holdReleaseFactory) {
        Throwable firstFailure = null;
        for (List<Long> wave : ColorWaveScheduler.waves(tasks.keySet(), mode).values()) {
            List<Long> submittedKeys = new ArrayList<>(wave.size());
            for (Long key : wave) {
                if (holdReleaseFactory != null) {
                    submitHeld(key, tasks.get(key), holdReleaseFactory.apply(key));
                } else {
                    submit(key, tasks.get(key));
                }
                submittedKeys.add(key);
            }
            try {
                joinAll(submittedKeys);
            } catch (Throwable t) {
                if (firstFailure == null) {
                    firstFailure = t;
                }
            }
        }
        if (firstFailure != null) {
            rethrow(firstFailure);
        }
    }

    private void await(Entry entry) {
        if (isWorkerThread()) {
            helpUntilDone(entry);
            if (entry.future.isCompletedExceptionally()) {
                rethrow(unwrap(entry));
            }
            return;
        }
        try {
            entry.future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new java.util.concurrent.CompletionException(e);
        } catch (ExecutionException e) {
            rethrow(e.getCause() != null ? e.getCause() : e);
        }
    }

    /** Extracts the failure cause of an exceptionally completed future. */
    private static Throwable unwrap(Entry entry) {
        try {
            entry.future.get();
            return null;
        } catch (ExecutionException e) {
            return e.getCause() != null ? e.getCause() : e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return e;
        }
    }

    private void helpUntilDone(Entry target) {
        while (!target.future.isDone()) {
            Entry help = null;
            for (Entry candidate : entries.values()) {
                if (!candidate.started.get() && !candidate.future.isDone()) {
                    help = candidate;
                    break;
                }
            }
            if (help != null) {
                runEntry(help);
                continue;
            }
            // Every queued entry has started; its thread progresses on its
            // own. Park briefly instead of busy-spinning.
            try {
                target.future.get(1, TimeUnit.MILLISECONDS);
            } catch (TimeoutException ignored) {
                // Re-scan for helpable entries.
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                rethrow(e);
                return;
            } catch (ExecutionException e) {
                return; // surfaced by the caller via unwrap()
            }
        }
    }

    private static void rethrow(Throwable t) {
        if (t instanceof RuntimeException) {
            throw (RuntimeException) t;
        }
        if (t instanceof Error) {
            throw (Error) t;
        }
        throw new java.util.concurrent.CompletionException(t);
    }

    /** Drops any tracked entry for {@code key} without waiting for it. */
    public void forget(long key) {
        entries.remove(key);
    }

    public boolean isTracked(long key) {
        return entries.containsKey(key);
    }

    /** Keys of currently tracked entries whose future is not done yet. */
    public List<Long> pendingKeys() {
        List<Long> keys = new ArrayList<>();
        for (Entry entry : entries.values()) {
            if (!entry.future.isDone()) {
                keys.add(entry.key);
            }
        }
        return keys;
    }

    public long submitted() {
        return submitted.get();
    }

    public long completed() {
        return completed.get();
    }

    public long failures() {
        return failures.get();
    }

    /** Submits coalesced onto an already-tracked in-flight entry. */
    public long duplicates() {
        return duplicates.get();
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
        for (Entry entry : entries.values()) {
            if (!entry.started.get()) {
                entry.future.completeExceptionally(
                        new RejectedExecutionException("SuperChunk-Populate pool is closed"));
            }
        }
        entries.clear();
    }
}
