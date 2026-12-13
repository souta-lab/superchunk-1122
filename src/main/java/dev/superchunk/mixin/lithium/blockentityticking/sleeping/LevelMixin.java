// q-superchunk-port-0245: adapted from upstream SuperChunk (Lithium, MC 1.21).
package dev.superchunk.mixin.lithium.blockentityticking.sleeping;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// 1.21 Level#tickBlockEntities/shouldTickBlocksAt(BlockPos) ->
// 1.12.2 World#updateEntities inline
//   isBlockLoaded(pos,false) && worldBorder.contains(pos)
// before ((ITickable)tile).update(). Null-pos guard preserved.
//
// MERGED (sc-partial2-1213, AUDIT §18): the chunk_tickable optimisation
// (upstream world.chunk_tickable: cache the last chunk position that
// answered "tickable" and answer repeat queries for the same chunk
// without re-walking the chunk map) used to live in
// blockentityticking/chunk_tickable/LevelMixin as a second @Redirect on
// this exact call site. Two redirects cannot own one site, so the cache
// is folded into this handler — this mixin is the site's sole owner.
// Soundness: the cache is reset at the head of every updateEntities
// pass, and within one pass a chunk's loaded state cannot go from
// loaded to unloaded (chunk unloading runs on the provider/player-map
// path outside updateEntities), so a cached "true" can never outlive
// the pass that earned it. Only positive answers are cached.
@Mixin(World.class)
public class LevelMixin {

    @Unique
    private long superchunk$lastTickableChunkPos = Long.MIN_VALUE;

    @Inject(method = "updateEntities", at = @At("HEAD"))
    private void superchunk$resetTickableChunkCache(CallbackInfo ci) {
        this.superchunk$lastTickableChunkPos = Long.MIN_VALUE;
    }

    @Redirect(method = "updateEntities",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;isBlockLoaded(Lnet/minecraft/util/math/BlockPos;Z)Z"))
    private boolean superchunk$shouldTickBlockPosFilterNull(World instance, BlockPos pos, boolean allowEmpty) {
        if (pos == null) {
            return false;
        }
        long chunkPos = (((long) (pos.getX() >> 4)) << 32) | ((long) (pos.getZ() >> 4) & 0xFFFFFFFFL);
        if (chunkPos == this.superchunk$lastTickableChunkPos) {
            return true;
        }
        boolean loaded = instance.isBlockLoaded(pos, allowEmpty);
        if (loaded) {
            this.superchunk$lastTickableChunkPos = chunkPos;
        }
        return loaded;
    }
}
