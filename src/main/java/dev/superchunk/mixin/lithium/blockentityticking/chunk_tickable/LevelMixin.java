// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.blockentityticking.chunk_tickable;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

// 1.21 Level#tickBlockEntities/shouldTickBlocksAt(BlockPos) ->
// 1.12.2 World#updateEntities inline isBlockLoaded(pos,false) check.
// Chunk-position caching preserved (same chunk as previous TE => tickable).
// TODO(verify): injection point; ChunkPos.asLong(BlockPos) has no 1.12.2
// equivalent, inlined as ((x>>4)<<32)|(z>>4). Also note sleeping/LevelMixin
// redirects the same call site - only one may own it if both registered.
@Mixin(World.class)
public class LevelMixin {

    @Unique
    private long superchunk$lastTickableChunkPos = Long.MIN_VALUE;

    @Redirect(method = "updateEntities",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;isBlockLoaded(Lnet/minecraft/util/math/BlockPos;Z)Z"))
    private boolean superchunk$optimizedShouldTick(World instance, BlockPos pos, boolean allowEmpty) {
        if (pos == null) {
            return false;
        }
        long chunkPos = (((long) (pos.getX() >> 4)) << 32) | ((long) (pos.getZ() >> 4) & 0xFFFFFFFFL);
        if (chunkPos == this.superchunk$lastTickableChunkPos) {
            return true;
        }
        boolean b = instance.isBlockLoaded(pos, allowEmpty);
        if (b) {
            this.superchunk$lastTickableChunkPos = chunkPos;
        }
        return b;
    }
}
