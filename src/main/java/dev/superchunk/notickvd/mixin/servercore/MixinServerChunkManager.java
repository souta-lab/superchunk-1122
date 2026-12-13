package dev.superchunk.notickvd.mixin.servercore;

import dev.superchunk.notickvd.common.IPendingBroadcast;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

/**
 * 1.12.2 transcription of upstream
 * {@code notickvd.mixin.servercore.MixinServerChunkManager}.
 *
 * <p>Upstream was a {@code @Pseudo} MixinSquared target-handler into the
 * ServerCore mod's {@code ServerChunkCacheMixin.broadcastChanges}, applying
 * the same accessible-chunk redirect as the main
 * {@code MixinServerChunkManager} when ServerCore was present.
 *
 * <p>TODO(1122): ServerCore (and MixinSquared's target-handler mechanism as
 * vendored upstream) do not exist in the 1.12.2 mod ecosystem in this form,
 * and 1.12.2 has no broadcastChanges pass to redirect into (see the main
 * MixinServerChunkManager's TODO). Retained as a pseudo-registered no-op
 * carrying the shared decision helper; if a ServerCore-equivalent appears
 * on 1.12.2, hang the redirect there.
 */
@Pseudo
@Mixin(WorldServer.class)
public abstract class MixinServerChunkManager {

    /** Shared upstream decision: visit the chunk only if it has pending broadcasts. */
    private static Chunk superchunk$includeAccessibleChunks(Chunk tickingChunk, Object holder) {
        if (holder instanceof IPendingBroadcast pending
                && !pending.superchunk$hasPendingBroadcast()) {
            return null;
        }
        return tickingChunk;
    }
}
