package dev.superchunk.mixin.dist;

import dev.superchunk.config.PlayerLatency;
import dev.superchunk.latency.PlayerLatencyMetrics;
import net.minecraft.server.management.PlayerChunkMap;
import net.minecraft.server.management.PlayerChunkMapEntry;
import net.minecraft.world.WorldServer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * SuperChunk {@code dist.latencyMetrics} — proof metrics (metric a: collect-miss counter) on
 * vanilla {@link PlayerChunkMap}. Transcribed from upstream
 * {@code MixinPlayerChunkSenderLatencyMetrics}; every hook is a checked no-op while OFF.
 * Nothing here mutates sender state; it only observes. (Metric c, send-latency stamps, lives
 * in {@code MixinPlayerChunkMapEntryLatencyMetrics} because in 1.12.2 the ready/send moments
 * are PlayerChunkMapEntry events, not PlayerChunkSender events.)
 *
 * <p>// PORT-NOTE: upstream counted collectChunksToSend probes arithmetically
 * (attempts = min(floor(batchQuota), pending) etc., misses = attempts - collected) and
 * flushed per player once a second from sendNextChunks. 1.12.2 has no quota and no
 * per-player sender: PlayerChunkMap.tick probes every entry in entriesWithoutChunks and
 * removes the ones it could send (providePlayerChunk + sendToPlayers). So attempts = the
 * two pending lists' sizes at tick HEAD, sent = how many entries left those lists by RETURN,
 * misses = attempts - sent (entries probed but not sendable this tick — the same defect
 * shape upstream measured), flushed once per second per world (world name, since the map is
 * per-world here, not per-player).
 */
@Mixin(PlayerChunkMap.class)
public abstract class MixinPlayerChunkMapLatencyMetrics {

    @Shadow
    @Final
    private List<PlayerChunkMapEntry> entriesWithoutChunks;

    @Shadow
    @Final
    private List<PlayerChunkMapEntry> pendingSendToPlayers;

    @Shadow
    @Final
    private WorldServer world;

    @Unique
    private int superchunk$collectAttempts;

    @Unique
    private int superchunk$collectMisses;

    @Unique
    private int superchunk$attemptsThisCall;

    @Unique
    private int superchunk$pendingThisCall;

    @Unique
    private long superchunk$lastFlushMillis;

    @Inject(method = "tick", at = @At("HEAD"), require = 0)
    private void superchunk$flushPerSecond(CallbackInfo ci) {
        if (!PlayerLatency.LATENCY_METRICS) return;
        // Lazy collector start: first send tick == there is something to measure.
        PlayerLatencyMetrics.ensureStarted();
        final long now = System.currentTimeMillis();
        if (this.superchunk$lastFlushMillis == 0L) {
            this.superchunk$lastFlushMillis = now;
            return;
        }
        if (now - this.superchunk$lastFlushMillis >= 1000L) {
            PlayerLatencyMetrics.logCollectStats(this.world.provider.getDimensionType().getName(),
                    this.superchunk$collectAttempts, this.superchunk$collectMisses,
                    this.entriesWithoutChunks.size() + this.pendingSendToPlayers.size());
            this.superchunk$collectAttempts = 0;
            this.superchunk$collectMisses = 0;
            this.superchunk$lastFlushMillis = now;
        }
    }

    @Inject(method = "tick", at = @At("HEAD"), require = 0, order = 900)
    private void superchunk$countAttempts(CallbackInfo ci) {
        if (!PlayerLatency.LATENCY_METRICS) return;
        this.superchunk$attemptsThisCall = this.entriesWithoutChunks.size() + this.pendingSendToPlayers.size();
        this.superchunk$pendingThisCall = this.superchunk$attemptsThisCall;
    }

    @Inject(method = "tick", at = @At("RETURN"), require = 0)
    private void superchunk$countMisses(CallbackInfo ci) {
        if (!PlayerLatency.LATENCY_METRICS) return;
        final int attempts = this.superchunk$attemptsThisCall;
        this.superchunk$attemptsThisCall = 0;
        // Entries that left the pending lists during this tick were sent; the rest were probed
        // and missed (chunk not generated/populated yet). PORT-NOTE: entries can also be
        // *added* during the tick (markDirty/entryChanged paths run on the same thread);
        // clamping at 0 keeps that approximation from going negative.
        final int stillPending = this.entriesWithoutChunks.size() + this.pendingSendToPlayers.size();
        final int sent = Math.max(0, this.superchunk$pendingThisCall - stillPending);
        this.superchunk$collectAttempts += attempts;
        this.superchunk$collectMisses += Math.max(0, attempts - sent);
    }
}
