package dev.superchunk.mixin.chunkio;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;
import net.minecraft.world.gen.ChunkProviderServer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.IOException;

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
 * is cancelled instead, so the chunk keeps its in-memory state and stays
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
 */
@Mixin(AnvilChunkLoader.class)
public abstract class PopulatedSaveGuardMixin {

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
     * Unit F phase trace (q-superchunk-port-0396): snapshot every save
     * attempt at HEAD — before this guard's own wait/skip logic — so the
     * recorded sections hash and neighbour populate-completion times
     * describe the exact state the save is about to serialise (or, in
     * strict form, is about to refuse to serialise). Opt-in via
     * {@code chunkio.phaseTrace}; a no-op in normal operation.
     */
    @Inject(method = "saveChunk", at = @At("HEAD"))
    private void superchunk$phaseTraceBeforeSave(World world, Chunk chunk,
                                                 CallbackInfo ci) {
        if (chunk == null || !SuperChunkMod.config().phaseTrace()
                || !SuperChunkMod.config().chunkSystemEnabled()
                || !(world instanceof WorldServer)) {
            return;
        }
        ChunkProviderServer provider = ((WorldServer) world).getChunkProvider();
        ChunkSystem system = ChunkSystem.getOrCreateForSpawn(provider);
        dev.superchunk.chunkio.PhaseTrace.recordSaveAttempt(chunk, system);
    }

    @Inject(method = "saveChunk", at = @At("HEAD"))
    private void superchunk$awaitPopulatedBeforeSave(World world, Chunk chunk,
                                                     CallbackInfo ci) throws IOException {
        if (chunk == null) {
            return;
        }
        if (!SuperChunkMod.config().chunkSystemEnabled() || !(world instanceof WorldServer)) {
            return;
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
            return;
        }
        boolean anyPending = false;
        for (int[] d : sources) {
            if (!system.isPopulated(chunk.x + d[0], chunk.z + d[1])) {
                anyPending = true;
                break;
            }
        }
        if (!anyPending) {
            return;
        }
        long allowanceMs = superchunk$waveAllowanceMs();
        if (allowanceMs <= 0L) {
            BUDGET_SPENT.incrementAndGet();
            if (strict) {
                superchunk$skipSave(chunk, ci, "save-wave budget already spent");
            }
            return;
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
                superchunk$skipSave(chunk, ci,
                        "cascade source still unpopulated after " + allowanceMs + "ms wait");
                return;
            }
            SUPERCHUNK_LOGGER.warn(
                    "PopulatedSaveGuard: chunk {},{} still unpopulated after {}ms wait; saving as-is (timeouts={})",
                    chunk.x, chunk.z, allowanceMs, TIMEOUTS.get());
        }
    }

    /**
     * Strict form: cancels this save so the unpopulated chunk is not
     * written as-is. Nothing about the chunk is consumed, so it stays
     * dirty and the next save wave retries it.
     */
    private static void superchunk$skipSave(Chunk chunk, CallbackInfo ci, String reason) {
        SKIPS.incrementAndGet();
        SUPERCHUNK_LOGGER.warn(
                "PopulatedSaveGuard(strict): skipping save of unpopulated chunk {},{} ({}); chunk stays dirty (skips={})",
                chunk.x, chunk.z, reason, SKIPS.get());
        ci.cancel();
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
