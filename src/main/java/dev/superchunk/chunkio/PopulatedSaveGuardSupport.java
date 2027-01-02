package dev.superchunk.chunkio;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * census301 issue 1 guard (q-superchunk-port-0357), drive path redesigned
 * in q-superchunk-port-0360 after the q-0359 verdict.
 *
 * <p>Populate drive lives in normal operation, not at save time:
 * {@code ChunkSystem.submitPopulateAround} demands POPULATED for a chunk
 * and its neighbourhood the moment the chunk becomes ACCESSIBLE, and the
 * scheduler completes it asynchronously. The q-0357 form of this guard
 * instead waited up to 30 s <em>per chunk</em> on the saving thread; in
 * the shutdown save that serialised into 30 s x N chunks, the harness
 * killed the process mid-save, and only 275/625 (guard-off arm) and
 * 131/625 (guard-on arm) chunks reached disk (q-0359 measurement).
 *
 * <p>This guard is now only a bounded mop-up. All waits inside one save
 * wave share a single total budget ({@link #SAVE_WAVE_BUDGET_MS}); each
 * unpopulated chunk may wait only for the budget remaining in the wave,
 * and once the budget is spent the save proceeds as-is immediately. A
 * wave is a burst of guard waits with no gap larger than
 * {@link #SAVE_WAVE_GAP_MS}; the first wait after a longer quiet period
 * opens a fresh wave with a fresh budget. Total guard delay in any save
 * is therefore bounded by the budget, never by the chunk count, and the
 * guard still never drops a chunk.
 *
 * <p><b>Strict form (q-superchunk-port-0393, census301 Phase 1A unit B):</b>
 * with {@code chunkio.saveGuardStrict=true} the bounded form's fallback
 * changes: a chunk that is still unpopulated when its wait ends (or when
 * the wave budget is already spent) is <em>not</em> saved as-is. The save
 * is skipped instead, so the chunk keeps its in-memory state and stays
 * dirty for the next save wave, which retries it with a fresh budget.
 * The wait itself stays bounded by the same wave budget; only the
 * exhaustion fallback differs. This is the measurement form: a TP=0
 * chunk never reaches disk, at the price of not being persisted until a
 * later wave saves it populated. Normal operation (default) keeps the
 * bounded save-as-is form above.
 *
 * <p><b>Neighbourhood extension (q-superchunk-port-0397, census301
 * Phase 1A unit D):</b> in strict form the guard's condition widens from
 * the chunk's own TP to the full cascade-source set. Vanilla decoration
 * for a chunk writes into its east / south / south-east neighbours, so
 * the populates that can still write into this chunk are its own and
 * those of the west, north and north-west neighbours:
 * {@code S = {(x,z), (x-1,z), (x,z-1), (x-1,z-1)}}. If any loaded member
 * of S has not reached POPULATED when the (shared, still bounded) wait
 * ends, the strict save is skipped the same way, because saving now
 * would persist a pre-cascade state that the pending neighbour populate
 * then overwrites in memory only. Unloaded members cannot run a
 * cascade and do not block the save. The non-strict form is unchanged:
 * it still guards only the chunk itself and still saves as-is.
 *
 * <p><b>3x3 widening (q-superchunk-port-0400, unit D'):</b> the unit F
 * PREREG leg (q-superchunk-port-0398) reduced Sections differing from
 * 193 to 154, but 26 differing chunks still had a pending cascade
 * source at their final save, so the PREREG secondary rule classified
 * unit D as under-scoped rather than rejected: S widens from the 2x2
 * cascade-source set to the full 3x3 neighbourhood (self + all eight
 * neighbours). The extra members cover second-order writes the 2x2 set
 * cannot see — a neighbour's populate whose own decoration cascade is
 * itself triggered/written across the shared edge, and structure or
 * light propagation steps that cross one chunk further. The
 * {@code PhaseTrace} classifier widens in lockstep
 * ({@code cascadePending3x3}) so instrument and guard keep the same S,
 * as the unit F PREREG connection condition requires.
 *
 * <p><b>Caller-side exclusion form (q-superchunk-port-0433, PREREG-0432
 * §2):</b> the strict skip used to be a {@code CallbackInfo.cancel()} on
 * a non-cancellable HEAD inject into {@code AnvilChunkLoader.saveChunk},
 * which threw {@code CancellationException} and crashed the server
 * (q-superchunk-port-0431, H-cancel confirmed). The skip now lives on
 * the caller side: this class only <em>decides</em>
 * ({@link #superchunk$skipReason(World, Chunk)}), and
 * {@code ChunkProviderServerMixin} redirects the
 * {@code IChunkLoader.saveChunk} call inside
 * {@code ChunkProviderServer.saveChunkData} so a skipped chunk's save
 * call is simply never made. No cancellable inject and no
 * {@code CallbackInfo.cancel()} remain anywhere in the guard. The
 * census behind PREREG-0432 §2-2-3 found {@code saveChunkData} is the
 * only caller of {@code saveChunk} in vanilla 1.12.2, so the phase
 * trace snapshot also moved into that redirect handler (recorded
 * before the decision, exactly once per save attempt).
 *
 * <p><b>Dirty preservation (PREREG-0432 §2-2-5, point V1):</b> vanilla
 * clears the modified flag in exactly one place,
 * {@code ChunkProviderServer.saveChunks} immediately after
 * {@code saveChunkData} returns — not inside {@code saveChunk} and not
 * inside {@code saveChunkData}. A skipped chunk would therefore still
 * be marked clean by {@code saveChunks}; the redirect handler marks it
 * modified at decision time and {@code ChunkProviderServerMixin}
 * re-marks every drained member of {@link #SKIPPED_DIRTY} when
 * {@code saveChunks} returns, so a skipped chunk stays dirty and the
 * next save wave retries it.
 *
 * <p><b>Port note (q-superchunk-port-0568):</b> this class, the anchor
 * mixin {@code PopulatedSaveGuardMixin}, the caller-side hooks in
 * {@code ChunkProviderServerMixin} and the {@code ChunkSystem}
 * populated queries were ported from the feat/sc-phase1a447-1220
 * lineage (units B strict / D / D-prime, q-0357..q-0437) onto the K2
 * main line, where the guard had never been integrated and the
 * ACCESSIBLE-then-POPULATED save exposure was still open. The only
 * deliberate omission is the PhaseTrace instrument behind
 * {@link #superchunk$recordTraceIfEnabled(World, Chunk)}; see that
 * method's javadoc.
 */
public final class PopulatedSaveGuardSupport {

    private PopulatedSaveGuardSupport() {
    }

    private static final Logger SUPERCHUNK_LOGGER = LogManager.getLogger("SuperChunk-ChunkIO");
    /** Total populate-wait budget shared by every guard wait in one save wave. */
    private static final long SAVE_WAVE_BUDGET_MS = 20_000L;
    /** Quiet gap after which the next guard wait opens a new save wave. */
    private static final long SAVE_WAVE_GAP_MS = 10_000L;
    /**
     * Maximum total time (ms) spent retrying guard-skipped chunks during
     * server shutdown before falling back to force-save as-is so no chunk
     * is ever lost on shutdown (q-superchunk-port-0583).
     */
    static final long SHUTDOWN_DRAIN_BUDGET_MS = 120_000L;
    private static final java.util.concurrent.atomic.AtomicLong WAITS =
            new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong TIMEOUTS =
            new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong BUDGET_SPENT =
            new java.util.concurrent.atomic.AtomicLong();
    /** Strict form only: saves skipped because the chunk stayed unpopulated. */
    private static final java.util.concurrent.atomic.AtomicLong SKIPS =
            new java.util.concurrent.atomic.AtomicLong();
    /** Strict shutdown drain: retry passes executed after initial saveChunks pass. */
    private static final java.util.concurrent.atomic.AtomicLong SHUTDOWN_RETRIES =
            new java.util.concurrent.atomic.AtomicLong();
    /** Strict shutdown drain: chunks force-saved as-is after drain budget exhaustion. */
    private static final java.util.concurrent.atomic.AtomicLong SHUTDOWN_FORCE_SAVES =
            new java.util.concurrent.atomic.AtomicLong();
    /** Set true on FMLServerStoppingEvent, reset false on FMLServerAboutToStartEvent. */
    private static final java.util.concurrent.atomic.AtomicBoolean SERVER_STOPPING =
            new java.util.concurrent.atomic.AtomicBoolean();
    /** Thread-local bypass used only by the shutdown last-resort force-save fallback. */
    private static final ThreadLocal<Boolean> FORCE_SAVE_BYPASS =
            ThreadLocal.withInitial(() -> Boolean.FALSE);
    /**
     * Thread-local shutdown drain deadline (nanoTime) active while
     * {@link #drainSkippedLoop} is running (q-superchunk-port-0591).
     * Non-null suppresses {@link #SAVE_WAVE_GAP_MS} auto-reopening and
     * clamps every wave allowance to the remaining shutdown drain budget.
     */
    private static final ThreadLocal<Long> DRAIN_DEADLINE_NANOS = new ThreadLocal<>();
    /** nanoTime deadline of the current save wave; 0 = no wave open. */
    private static final java.util.concurrent.atomic.AtomicLong WAVE_DEADLINE_NANOS =
            new java.util.concurrent.atomic.AtomicLong();
    /** nanoTime of the most recent guard wait completion (wave-gap detection). */
    private static final java.util.concurrent.atomic.AtomicLong LAST_WAIT_NANOS =
            new java.util.concurrent.atomic.AtomicLong();
    /**
     * Chunks whose save was skipped in strict form and that must stay
     * dirty (point V1 above). Weak keys: an unloaded skipped chunk
     * drops out on its own. Drained by the {@code saveChunks} RETURN
     * hook in {@code ChunkProviderServerMixin}.
     */
    private static final Set<Chunk> SKIPPED_DIRTY =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    /**
     * Returns the populate-wait allowance (ms) for one chunk: the time
     * left in the current save wave's shared budget, opening a new wave
     * when the previous wait completed longer than {@link #SAVE_WAVE_GAP_MS}
     * ago (outside shutdown drain). Returns 0 when the wave budget or
     * active shutdown drain budget is already spent.
     *
     * <p>Fix (q-superchunk-port-0591): {@link #LAST_WAIT_NANOS} is now
     * stamped when a wait <em>completes</em> (or when a budget-spent skip
     * is recorded), not before waiting. Previously, stamping at wait entry
     * meant any wait lasting {@code (SAVE_WAVE_GAP_MS, SAVE_WAVE_BUDGET_MS]}
     * (10–20s) caused the very next chunk to observe {@code now - last > 10s}
     * and spuriously open a brand-new 20s wave budget mid-wave. During
     * shutdown drain ({@link #DRAIN_DEADLINE_NANOS} non-null), gap-based
     * reopening is also disabled and the returned allowance is clamped to
     * the remaining drain deadline.
     */
    private static long superchunk$waveAllowanceMs() {
        return waveAllowanceMs(System.nanoTime(), DRAIN_DEADLINE_NANOS.get());
    }

    /** Package-private testable core of {@link #superchunk$waveAllowanceMs()}. */
    static long waveAllowanceMs(long nowNanos, Long drainDeadlineNanos) {
        if (drainDeadlineNanos != null) {
            long drainRemainingMs = (drainDeadlineNanos - nowNanos) / 1_000_000L;
            if (drainRemainingMs <= 0L) {
                return 0L;
            }
        }
        long last = LAST_WAIT_NANOS.get();
        long deadline = WAVE_DEADLINE_NANOS.get();
        boolean gapExpired = drainDeadlineNanos == null
                && last != 0L
                && nowNanos - last > SAVE_WAVE_GAP_MS * 1_000_000L;
        if (deadline == 0L || gapExpired) {
            long fresh = nowNanos + SAVE_WAVE_BUDGET_MS * 1_000_000L;
            if (WAVE_DEADLINE_NANOS.compareAndSet(deadline, fresh)) {
                deadline = fresh;
                LAST_WAIT_NANOS.set(nowNanos);
            } else {
                deadline = WAVE_DEADLINE_NANOS.get();
            }
        }
        long remainingMs = Math.max(0L, (deadline - nowNanos) / 1_000_000L);
        if (drainDeadlineNanos != null) {
            long drainRemainingMs = Math.max(0L, (drainDeadlineNanos - nowNanos) / 1_000_000L);
            return Math.min(remainingMs, drainRemainingMs);
        }
        return remainingMs;
    }

    /** Records completion of a guard wait or budget-spent check for quiet-gap measurement. */
    static void markWaitActivity(long nowNanos) {
        LAST_WAIT_NANOS.set(nowNanos);
    }

    /**
     * Unit F phase trace hook point (q-superchunk-port-0396 on the
     * originating branch): on that branch this snapshot one save
     * attempt — before this guard's own wait/skip decision — into
     * {@code dev.superchunk.chunkio.PhaseTrace}, called by the
     * {@code saveChunkData} redirect handler in
     * {@code ChunkProviderServerMixin}, the only save path in vanilla
     * 1.12.2 (PREREG-0432 §2-2-3 census), so every attempt is recorded
     * exactly once, including attempts the guard then skips.
     *
     * <p>Port disposition (q-superchunk-port-0568): the PhaseTrace
     * instrument itself is not on this branch — it reads
     * populate-completion timestamps and hashes that only the
     * originating branch's {@code ChunkSystem} records, so porting it
     * is a separate item. The hook keeps its exact call position
     * (first statement of the redirect handler) and this body stays a
     * no-op until that port fills it in. The guard decision below does
     * not depend on the trace in any way.
     */
    public static void superchunk$recordTraceIfEnabled(World world, Chunk chunk) {
        // Intentionally empty on this branch; see the port note above.
    }

    /**
     * The guard decision, caller-side form (PREREG-0432 §2-2-1):
     * evaluates the bounded wait for {@code chunk} exactly as the old
     * HEAD inject did and returns the skip reason when the save must
     * be skipped (strict form only: wave budget already spent, or a
     * cascade source still unpopulated when the wait ends), or
     * {@code null} when the save must proceed. Recording the skip
     * (SKIPS counter, WARN, dirty registry) happens here, at decision
     * time; the caller ({@code ChunkProviderServerMixin}'s redirect
     * handler) only omits the {@code saveChunk} call.
     */
    public static String superchunk$skipReason(World world, Chunk chunk) {
        if (chunk == null) {
            return null;
        }
        if (Boolean.TRUE.equals(FORCE_SAVE_BYPASS.get())) {
            return null;
        }
        if (!SuperChunkMod.config().chunkSystemEnabled() || !(world instanceof WorldServer)) {
            return null;
        }
        boolean strict = SuperChunkMod.config().saveGuardStrict();
        // Cascade sources that can still write into this chunk: itself,
        // plus (strict form only) the full 3x3 neighbourhood since
        // q-superchunk-port-0400 (unit D'): the original 2x2 cascade
        // sources west / north / north-west, widened to all eight
        // neighbours by the unit F PREREG secondary rule.
        // PopulateOrder sequence (z ascending, then x ascending) so the
        // guard's await/submit walk visits sources in the same fixed
        // order the populates themselves are dispatched in
        // (q-superchunk-port-0603; previously {0,0} went first, ahead of
        // its own predecessors).
        int[][] sources = strict
                ? new int[][]{{-1, -1}, {0, -1}, {1, -1}, {-1, 0}, {0, 0},
                        {1, 0}, {-1, 1}, {0, 1}, {1, 1}}
                : new int[][]{{0, 0}};
        ChunkProviderServer provider = ((WorldServer) world).getChunkProvider();
        ChunkSystem system = ChunkSystem.getOrCreateForSpawn(provider);
        if (system == null) {
            return null;
        }
        boolean anyPending = false;
        for (int[] d : sources) {
            int sx = chunk.x + d[0];
            int sz = chunk.z + d[1];
            // q-superchunk-port-0709 (Seat A): self (0,0) also uses
            // isNeighbourCascadeSettled so cascadeSuppressed dependency-only
            // frontier chunks (cx=34/cz=23, targetStatus < POPULATED) are
            // treated as settled for themselves instead of provoking
            // hash-order submitPopulateSingle during saveChunks.
            if (!system.isNeighbourCascadeSettled(sx, sz)) {
                anyPending = true;
                break;
            }
        }
        if (!anyPending) {
            return null;
        }
        long allowanceMs = superchunk$waveAllowanceMs();
        if (allowanceMs <= 0L) {
            markWaitActivity(System.nanoTime());
            BUDGET_SPENT.incrementAndGet();
            if (strict) {
                return superchunk$recordSkip(chunk, "save-wave budget already spent");
            }
            return null;
        }
        WAITS.incrementAndGet();
        // One shared deadline for the whole source set, so the wave
        // budget bounds the total wait, never wait-per-source.
        long deadlineNanos = System.nanoTime() + allowanceMs * 1_000_000L;
        boolean populated = true;
        try {
            for (int[] d : sources) {
                int sx = chunk.x + d[0];
                int sz = chunk.z + d[1];
                if (system.isNeighbourCascadeSettled(sx, sz)) {
                    continue;
                }
                long remainingMs = (deadlineNanos - System.nanoTime()) / 1_000_000L;
                if (remainingMs <= 0L || !system.awaitPopulated(sx, sz, remainingMs)) {
                    populated = false;
                }
            }
        } finally {
            markWaitActivity(System.nanoTime());
        }
        if (!populated) {
            TIMEOUTS.incrementAndGet();
            if (strict) {
                return superchunk$recordSkip(chunk,
                        "cascade source still unpopulated after " + allowanceMs + "ms wait");
            }
            SUPERCHUNK_LOGGER.warn(
                    "PopulatedSaveGuard: chunk {},{} still unpopulated after {}ms wait; saving as-is (timeouts={})",
                    chunk.x, chunk.z, allowanceMs, TIMEOUTS.get());
        }
        return null;
    }

    /**
     * Strict form: records a skipped save. Nothing about the chunk is
     * consumed, so it stays dirty and the next save wave retries it
     * (the dirty flag itself is defended at the caller side, see the
     * class javadoc point V1).
     */
    private static String superchunk$recordSkip(Chunk chunk, String reason) {
        SKIPS.incrementAndGet();
        SKIPPED_DIRTY.add(chunk);
        SUPERCHUNK_LOGGER.warn(
                "PopulatedSaveGuard(strict): skipping save of unpopulated chunk {},{} ({}); chunk stays dirty (skips={})",
                chunk.x, chunk.z, reason, SKIPS.get());
        return reason;
    }

    /**
     * Marks whether the server is in its stopping lifecycle
     * (q-superchunk-port-0583). Set {@code true} from
     * {@code FMLServerStoppingEvent} (which runs before
     * {@code MinecraftServer.stopServer()} saves worlds) and reset
     * {@code false} from {@code FMLServerAboutToStartEvent}.
     */
    public static void superchunk$markServerStopping(boolean stopping) {
        SERVER_STOPPING.set(stopping);
    }

    /**
     * Returns {@code true} when the server is shutting down and no
     * subsequent autosave wave will retry dirty chunks.
     */
    public static boolean superchunk$isShuttingDown(World world) {
        if (SERVER_STOPPING.get()) {
            return true;
        }
        if (world instanceof WorldServer) {
            net.minecraft.server.MinecraftServer server = ((WorldServer) world).getMinecraftServer();
            if (server != null && !server.isServerRunning()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Resets the shared save-wave deadline so the next retry pass opens
     * a fresh {@link #SAVE_WAVE_BUDGET_MS} allowance instead of
     * immediately hitting {@code save-wave budget already spent}.
     */
    public static void superchunk$resetWaveBudget() {
        WAVE_DEADLINE_NANOS.set(0L);
        LAST_WAIT_NANOS.set(0L);
    }

    /**
     * Shutdown drain for strict-mode skipped chunks (q-superchunk-port-0583):
     * during server shutdown, {@code ChunkProviderServer.saveChunks(true)}
     * is the final save pass — leaving skipped chunks dirty with no future
     * save wave silently drops them from disk (observed in q-0576 G1:
     * 598/625 and 621/625 saved, exact 1:1 match with strict skip coords).
     *
     * <p>This method retries the skipped chunks with fresh save-wave
     * budgets until all of them populate and save cleanly, bounded by
     * {@link #SHUTDOWN_DRAIN_BUDGET_MS}. If any chunk is still unpopulated
     * when the shutdown drain budget expires, it is force-saved as-is
     * under {@link #FORCE_SAVE_BYPASS} with a WARN so no chunk is ever
     * dropped on shutdown.
     */
    public static void superchunk$drainSkippedOnShutdown(
            List<Chunk> initialSkipped,
            java.util.function.Consumer<Chunk> saveChunkData) {
        drainSkippedLoop(
                initialSkipped,
                PopulatedSaveGuardSupport::superchunk$drainSkippedChunks,
                saveChunkData,
                Chunk::setModified,
                PopulatedSaveGuardSupport::superchunk$resetWaveBudget,
                System::nanoTime,
                SHUTDOWN_DRAIN_BUDGET_MS);
    }

    /**
     * Package-private testable core of {@link #superchunk$drainSkippedOnShutdown}:
     * drives bounded retry passes with fresh wave budgets and falls back
     * to force-saving remaining items under {@link #FORCE_SAVE_BYPASS} if
     * the shutdown drain budget is exhausted.
     *
     * @return number of chunks that had to be force-saved (0 means all
     *         chunks drained cleanly through the strict guard)
     */
    static <T> int drainSkippedLoop(
            List<T> initialSkipped,
            java.util.function.Supplier<List<T>> drainNextSkipped,
            java.util.function.Consumer<T> saveChunk,
            java.util.function.BiConsumer<T, Boolean> setModified,
            Runnable resetWaveBudget,
            java.util.function.LongSupplier nanoClock,
            long maxDrainBudgetMs) {
        if (initialSkipped == null || initialSkipped.isEmpty()) {
            return 0;
        }
        List<T> pending = new ArrayList<>(initialSkipped);
        long drainDeadlineNanos = nanoClock.getAsLong() + Math.max(0L, maxDrainBudgetMs) * 1_000_000L;
        int passes = 0;
        DRAIN_DEADLINE_NANOS.set(drainDeadlineNanos);
        try {
            while (!pending.isEmpty() && nanoClock.getAsLong() < drainDeadlineNanos) {
                passes++;
                SHUTDOWN_RETRIES.incrementAndGet();
                resetWaveBudget.run();
                SUPERCHUNK_LOGGER.info(
                        "PopulatedSaveGuard(strict): shutdown save retrying {} skipped chunk(s) with fresh wave budget (pass={})",
                        pending.size(), passes);
                List<T> unattempted = null;
                for (int i = 0; i < pending.size(); i++) {
                    if (nanoClock.getAsLong() >= drainDeadlineNanos) {
                        unattempted = new ArrayList<>(pending.subList(i, pending.size()));
                        break;
                    }
                    T chunk = pending.get(i);
                    saveChunk.accept(chunk);
                    setModified.accept(chunk, Boolean.FALSE);
                }
                List<T> nextPending = new ArrayList<>(drainNextSkipped.get());
                if (unattempted != null) {
                    nextPending.addAll(unattempted);
                }
                pending = nextPending;
                for (T stillSkipped : pending) {
                    setModified.accept(stillSkipped, Boolean.TRUE);
                }
            }
        } finally {
            DRAIN_DEADLINE_NANOS.remove();
        }
        if (pending.isEmpty()) {
            SUPERCHUNK_LOGGER.info(
                    "PopulatedSaveGuard(strict): shutdown save drained all skipped chunks cleanly (passes={}, shutdownForceSaves=0)",
                    passes);
            return 0;
        }
        int forceCount = pending.size();
        long totalForce = SHUTDOWN_FORCE_SAVES.addAndGet(forceCount);
        SUPERCHUNK_LOGGER.warn(
                "PopulatedSaveGuard(strict): shutdown drain budget ({}ms) exhausted with {} unpopulated chunk(s) remaining; force-saving as-is to prevent data loss (shutdownForceSaves={})",
                maxDrainBudgetMs, forceCount, totalForce);
        FORCE_SAVE_BYPASS.set(Boolean.TRUE);
        try {
            for (T chunk : pending) {
                saveChunk.accept(chunk);
                setModified.accept(chunk, Boolean.FALSE);
            }
        } finally {
            FORCE_SAVE_BYPASS.set(Boolean.FALSE);
            // Clear any stray entries so nothing leaks past shutdown.
            drainNextSkipped.get();
        }
        return forceCount;
    }

    /** Package-private read for unit tests verifying force-save bypass state. */
    static boolean isForceSaveBypassActive() {
        return Boolean.TRUE.equals(FORCE_SAVE_BYPASS.get());
    }

    /** Package-private read for unit tests verifying shutdown drain deadline propagation. */
    static Long currentDrainDeadlineNanos() {
        return DRAIN_DEADLINE_NANOS.get();
    }

    /**
     * Returns and clears the chunks skipped since the last drain, so
     * the {@code saveChunks} RETURN hook can re-mark them dirty after
     * vanilla's {@code setModified(false)} has run.
     */
    public static List<Chunk> superchunk$drainSkippedChunks() {
        synchronized (SKIPPED_DIRTY) {
            List<Chunk> drained = new ArrayList<>(SKIPPED_DIRTY);
            SKIPPED_DIRTY.clear();
            return drained;
        }
    }

    private static long guardWaits() {
        return WAITS.get();
    }

    private static long guardTimeouts() {
        return TIMEOUTS.get();
    }

    private static long guardBudgetSpent() {
        return BUDGET_SPENT.get();
    }

    private static long guardSkips() {
        return SKIPS.get();
    }

    private static long guardShutdownRetries() {
        return SHUTDOWN_RETRIES.get();
    }

    private static long guardShutdownForceSaves() {
        return SHUTDOWN_FORCE_SAVES.get();
    }
}
