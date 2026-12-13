package dev.superchunk.notickvd.mixin;

import dev.superchunk.notickvd.common.IPendingBroadcast;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.PlayerChunkMap.PlayerChunkMapEntry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/**
 * 1.12.2 transcription of upstream {@code notickvd.mixin.MixinChunkHolder}.
 *
 * <p>Upstream targeted 1.21 {@code ChunkHolder}: it exposed its section/light
 * change bitsets as {@link IPendingBroadcast} and redirected
 * {@code getTickingChunk()} inside {@code blockChanged}/{@code sectionLightChanged}
 * to the full chunk future. 1.12.2 has no ChunkHolder and no section/light
 * change bitsets; the holder is {@link PlayerChunkMapEntry}, whose pending
 * state is approximated by "chunk not yet sent to its listeners".
 *
 * <p>TODO(1122): the getTickingChunk redirects. In 1.12.2, block/light change
 * notification for a loaded chunk goes through World/Chunk directly (the
 * chunk exists or it does not), so there is no ticking-vs-full chunk
 * distinction to redirect. Integration stage should re-check notification
 * routing for no-tick chunks once the sending path is wired.
 */
@Mixin(PlayerChunkMapEntry.class)
public abstract class MixinChunkHolder implements IPendingBroadcast {

    @Shadow
    private boolean sentToPlayers;

    @Shadow
    private Chunk chunk;

    @Override
    public boolean superchunk$hasPendingBroadcast() {
        // TODO(1122): upstream also OR-ed hasChangedSections and the
        // block/sky light-change section filters; PlayerChunkMapEntry has no
        // equivalents (lighting lives in Chunk itself in 1.12.2).
        if (!this.sentToPlayers) {
            return true;
        }
        return this.chunk != null && this.chunk.isDirty();
    }
}
