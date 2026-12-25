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
    private static final java.util.concurrent.atomic.AtomicLong WAITS =
            new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong TIMEOUTS =
            new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong BUDGET_SPENT =
            new java.util.concurrent.atomic.AtomicLong();
    /** Strict form only: saves skipped because the chunk stayed unpopulated. */
    private static final java.util.concurrent.atomic.AtomicLong SKIPS =
            new java.util.concurrent.atomic.AtomicLong();
    /** nanoTime deadline of the current save wave; 0 = no wave open. */
    private static final java.util.concurrent.atomic.AtomicLong WAVE_DEADLINE_NANOS =
            new java.util.concurrent.atomic.AtomicLong();
    /** nanoTime of the most recent guard wait (wave-gap detection). */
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
     * when the previous wait is older than the wave gap. Returns 0 when
     * the wave budget is already spent.
     */
    private static long superchunk$waveAllowanceMs() {
        long now = System.nanoTime();
        long last = LAST_WAIT_NANOS.getAndSet(now);
        long deadline = WAVE_DEADLINE_NANOS.get();
        if (deadline == 0L || now - last > SAVE_WAVE_GAP_MS * 1_000_000L) {
            long fresh = now + SAVE_WAVE_BUDGET_MS * 1_000_000L;
            if (WAVE_DEADLINE_NANOS.compareAndSet(deadline, fresh)) {
                deadline = fresh;
            } else {
                deadline = WAVE_DEADLINE_NANOS.get();
            }
        }
        long remainingMs = (deadline - System.nanoTime()) / 1_000_000L;
        return Math.max(0L, remainingMs);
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
        if (!SuperChunkMod.config().chunkSystemEnabled() || !(world instanceof WorldServer)) {
            return null;
        }
        boolean strict = SuperChunkMod.config().saveGuardStrict();
        // Cascade sources that can still write into this chunk: itself,
        // plus (strict form only) the full 3x3 neighbourhood since
        // q-superchunk-port-0400 (unit D'): the original 2x2 cascade
        // sources west / north / north-west, widened to all eight
        // neighbours by the unit F PREREG secondary rule.
        int[][] sources = strict
                ? new int[][]{{0, 0}, {-1, 0}, {1, 0}, {0, -1}, {0, 1},
                        {-1, -1}, {1, -1}, {-1, 1}, {1, 1}}
                : new int[][]{{0, 0}};
        ChunkProviderServer provider = ((WorldServer) world).getChunkProvider();
        ChunkSystem system = ChunkSystem.getOrCreateForSpawn(provider);
        if (system == null) {
            return null;
        }
        boolean anyPending = false;
        for (int[] d : sources) {
            if (!system.isPopulated(chunk.x + d[0], chunk.z + d[1])) {
                anyPending = true;
                break;
            }
        }
        if (!anyPending) {
            return null;
        }
        long allowanceMs = superchunk$waveAllowanceMs();
        if (allowanceMs <= 0L) {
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
        for (int[] d : sources) {
            int sx = chunk.x + d[0];
            int sz = chunk.z + d[1];
            if (system.isPopulated(sx, sz)) {
                continue;
            }
            long remainingMs = (deadlineNanos - System.nanoTime()) / 1_000_000L;
            if (remainingMs <= 0L || !system.awaitPopulated(sx, sz, remainingMs)) {
                populated = false;
            }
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
}
