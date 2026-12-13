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
 * <p>TODO(1122): neither hook has a 1.12.2 counterpart point. 1.12.2 block
 * ticking runs inside {@link WorldServer} tick/updateEntities over loaded
 * chunks with no ticking/full distinction, and there is no simulation
 * distance to filter entities by (PlayerChunkMapEntry listeners are the only
 * proximity notion). The upstream decision logic is retained below as a
 * helper for the integration stage; no injection is registered from it yet.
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
