// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.blockentityticking.sleeping;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

// 1.21 Level#tickBlockEntities/shouldTickBlocksAt(BlockPos) ->
// 1.12.2 World#updateEntities inline
//   isBlockLoaded(pos,false) && worldBorder.contains(pos)
// before ((ITickable)tile).update(). Null-pos guard preserved.
// TODO(verify): injection point (call inside World#updateEntities);
// note chunk_tickable/LevelMixin redirects the same call - if both are
// registered, only one redirect may own this call site.
@Mixin(World.class)
public class LevelMixin {

    @Redirect(method = "updateEntities",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;isBlockLoaded(Lnet/minecraft/util/math/BlockPos;Z)Z"))
    private boolean superchunk$shouldTickBlockPosFilterNull(World instance, BlockPos pos, boolean allowEmpty) {
        if (pos == null) {
            return false;
        }
        return instance.isBlockLoaded(pos, allowEmpty);
    }
}
