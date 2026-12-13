package dev.superchunk.mixin.dist;

import dev.superchunk.config.FullSpeedLoading;
import net.minecraft.server.management.PlayerChunkMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/**
 * SuperChunk {@code dist.fullSpeedLoading} — lifts vanilla's server-side send-rate caps in
 * {@code PlayerChunkMap.tick}. Transcribed from upstream {@code MixinPlayerChunkSenderFullSpeed}.
 *
 * <p>Upstream pinned {@code PlayerChunkSender.desiredChunksPerTick} (the client slow-ack
 * shrink target) at the top of {@code sendNextChunks} and raise-only widened the
 * unacked-batch window in the ack hook.
 *
 * <p>// PORT-NOTE (1.12.2 shape): there is no desiredChunksPerTick, no batchQuota and no
 * ack window in 1.12.2. Vanilla {@code PlayerChunkMap.tick()} instead hard-codes two
 * per-tick loop caps: {@code int k = 49} generate+send iterations over entriesWithoutChunks
 * (plus a 50 ms wall budget) and {@code int i1 = 81} sends over pendingSendToPlayers. Those
 * constants are the exact 1.12.2 analogues of upstream's two knobs — k is the per-tick
 * budget (CHUNKS_PER_TICK), i1 is the ready-to-send window (MAX_UNACKED_BATCHES) — so they
 * are {@code @ModifyConstant}-pinned when the toggle is ON, and widened 10x for the wall
 * budget so the pinned counts are not cut short by the clock. When OFF every replacement
 * returns the vanilla constant: byte-identical behavior. No @Overwrite: other mods
 * (VintageFix/LoliASM/UT/StellarCore) hooking tick keep working; the plugin stands this
 * mixin down entirely on config OFF or competing-mod detection.
 */
@Mixin(PlayerChunkMap.class)
public abstract class MixinPlayerChunkMapFullSpeed {

    @ModifyConstant(method = "tick", constant = @Constant(intValue = 49), require = 0)
    private int superchunk$pinGenerateBudget(int vanilla) {
        return FullSpeedLoading.ENABLED ? (int) FullSpeedLoading.CHUNKS_PER_TICK : vanilla;
    }

    @ModifyConstant(method = "tick", constant = @Constant(intValue = 81), require = 0)
    private int superchunk$pinPendingBudget(int vanilla) {
        return FullSpeedLoading.ENABLED ? FullSpeedLoading.MAX_UNACKED_BATCHES : vanilla;
    }

    @ModifyConstant(method = "tick", constant = @Constant(longValue = 50000000L), require = 0)
    private long superchunk$widenWallBudget(long vanilla) {
        // vanilla: System.nanoTime() + 50ms for the entriesWithoutChunks loop.
        return FullSpeedLoading.ENABLED ? vanilla * 10L : vanilla;
    }
}
