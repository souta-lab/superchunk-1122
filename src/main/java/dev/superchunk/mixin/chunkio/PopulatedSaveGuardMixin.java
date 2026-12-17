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

    @Inject(method = "saveChunk", at = @At("HEAD"))
    private void superchunk$awaitPopulatedBeforeSave(World world, Chunk chunk,
                                                     CallbackInfo ci) throws IOException {
        if (chunk == null || chunk.isTerrainPopulated()) {
            return;
        }
        if (!SuperChunkMod.config().chunkSystemEnabled() || !(world instanceof WorldServer)) {
            return;
        }
        ChunkProviderServer provider = ((WorldServer) world).getChunkProvider();
        ChunkSystem system = ChunkSystem.getOrCreateForSpawn(provider);
        if (system == null) {
            return;
        }
        long allowanceMs = superchunk$waveAllowanceMs();
        if (allowanceMs <= 0L) {
            BUDGET_SPENT.incrementAndGet();
            return;
        }
        WAITS.incrementAndGet();
        boolean populated = system.awaitPopulated(chunk.x, chunk.z, allowanceMs);
        if (!populated) {
            TIMEOUTS.incrementAndGet();
            SUPERCHUNK_LOGGER.warn(
                    "PopulatedSaveGuard: chunk {},{} still unpopulated after {}ms wait; saving as-is (timeouts={})",
                    chunk.x, chunk.z, allowanceMs, TIMEOUTS.get());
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
}
