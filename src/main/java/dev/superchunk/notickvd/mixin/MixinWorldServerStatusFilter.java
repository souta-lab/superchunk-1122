package dev.superchunk.notickvd.mixin;

import dev.superchunk.notickvd.common.FilteredChunkIterator;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.Iterator;

/**
 * q-superchunk-port-0277: BlockTicking seat of the notickvd status
 * separation (audit section 2-6). {@code WorldServer#updateBlocks} polls
 * player-entry chunks plus Forge-persistent chunks through
 * {@code getPersistentChunkIterable}; the no-tick loader's chunks are
 * persistent (Forge force tickets), so without this filter they would
 * receive chunk ticks and random block ticks despite being loaded for
 * view only. The redirect wraps the iterable with
 * {@link FilteredChunkIterator}, dropping no-tick-only chunks from the
 * whole polling pass (chunk onTick, lightning/rain-snow rolls, and the
 * random tick loop all live in that pass).
 */
@Mixin(WorldServer.class)
public abstract class MixinWorldServerStatusFilter {

    // The redirected call is a this-call (receiver is the WorldServer
    // itself), so the handler takes the receiver as its first parameter.
    @Redirect(method = "updateBlocks", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/WorldServer;getPersistentChunkIterable(Ljava/util/Iterator;)Ljava/util/Iterator;", remap = false))
    private Iterator<Chunk> superchunk$filterNoTickOnlyChunks(WorldServer self, Iterator<Chunk> chunkIterator) {
        Iterator<Chunk> persistent = self.getPersistentChunkIterable(chunkIterator);
        return new FilteredChunkIterator(persistent, self);
    }
}
