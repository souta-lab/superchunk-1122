package dev.superchunk.notickvd.mixin;

import dev.superchunk.notickvd.common.IPendingBroadcast;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import org.spongepowered.asm.mixin.Mixin;

/**
 * 1.12.2 transcription of upstream {@code notickvd.mixin.MixinServerChunkManager}.
 *
 * <p>Upstream targeted 1.21 {@code ServerChunkCache.tickChunks}: it redirected
 * {@code ChunkHolder.getTickingChunk()} so FULL-but-not-ticking chunks were
 * still visited to flush pending broadcasts, and filtered the entity tick
 * list to simulation-distance chunks.
 *
 * <p>Resolution (q-superchunk-port-0277, status separation): neither hook
 * needs a 1.12.2 counterpart point in this class. The entity-tick filter is
 * realized at the per-object tick funnels instead
 * ({@code MixinWorldStatusGates}: entities and tile entities of no-tick-only
 * chunks do not tick), and the block-tick half at the polling iterable
 * ({@code MixinWorldServerStatusFilter}). The broadcast-flush half has no
 * 1.12.2 substance: block-change broadcasts for a chunk are delivered
 * through its PlayerChunkMapEntry, and a no-tick-only chunk by definition
 * has no entry and no watchers, so there is never a pending broadcast to
 * flush for it. The upstream decision logic is retained below as a helper
 * documenting the shape; no injection is registered from it.
 */
@Mixin(WorldServer.class)
public abstract class MixinServerChunkManager {

    /**
     * Upstream shape: a chunk outside the ticking range is visited only when
     * it has a pending broadcast; otherwise the ticking chunk is returned.
     */
    private static Chunk superchunk$includeAccessibleChunks(Chunk tickingChunk, Object holder) {
        if (holder instanceof IPendingBroadcast pending
                && !pending.superchunk$hasPendingBroadcast()) {
            return null;
        }
        return tickingChunk;
    }
}
