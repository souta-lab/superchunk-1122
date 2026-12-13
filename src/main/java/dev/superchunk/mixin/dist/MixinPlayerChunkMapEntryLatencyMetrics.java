package dev.superchunk.mixin.dist;

import dev.superchunk.config.PlayerLatency;
import dev.superchunk.latency.PlayerLatencyMetrics;
import net.minecraft.server.management.PlayerChunkMapEntry;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.Chunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * SuperChunk {@code dist.latencyMetrics} — metric c (send-latency stamp) on
 * {@link PlayerChunkMapEntry}. Transcribed from the sendChunk hook of upstream
 * {@code MixinPlayerChunkSenderLatencyMetrics}; checked no-op while OFF, observes only.
 *
 * <p>// PORT-NOTE: upstream read the holder's SERVER_ACCESSIBLE_CHUNK_SENDING completion
 * stamp (written by the C2ME chunk system) at sendChunk. 1.12.2 has no status ladder:
 * the moment a chunk becomes sendable is {@code providePlayerChunk} returning a populated
 * chunk, so this mixin stamps that moment itself (PlayerLatencyMetrics.recordReadyStamp)
 * and records {@code now - stamp} at sendToPlayers HEAD — the same pipeline-latency
 * semantics, measured at the 1.12.2 ready transition.
 */
@Mixin(PlayerChunkMapEntry.class)
public abstract class MixinPlayerChunkMapEntryLatencyMetrics {

    @Inject(method = "providePlayerChunk", at = @At("RETURN"), require = 0)
    private void superchunk$stampReady(boolean canGenerate, CallbackInfo ci) {
        if (!PlayerLatency.LATENCY_METRICS) return;
        PlayerChunkMapEntry self = (PlayerChunkMapEntry) (Object) this;
        Chunk chunk = self.getChunk();
        if (chunk != null && chunk.isPopulated()) {
            ChunkPos pos = self.getPos();
            PlayerLatencyMetrics.recordReadyStamp(ChunkPos.asLong(pos.x, pos.z), System.nanoTime());
        }
    }

    @Inject(method = "sendToPlayers", at = @At("HEAD"), require = 0)
    private void superchunk$stampSendLatency(CallbackInfo ci) {
        if (!PlayerLatency.LATENCY_METRICS) return;
        PlayerChunkMapEntry self = (PlayerChunkMapEntry) (Object) this;
        if (self.getChunk() == null) {
            return;
        }
        ChunkPos pos = self.getPos();
        final long readyNanos = PlayerLatencyMetrics.takeReadyStamp(ChunkPos.asLong(pos.x, pos.z));
        if (readyNanos != 0L) {
            PlayerLatencyMetrics.recordSendLatency(System.nanoTime() - readyNanos);
        }
    }
}
