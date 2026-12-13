// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.hopper;

import dev.superchunk.lithium.hopper.HopperHelper;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 1.12.2 mapping: neoforge LevelMixin target Level#markAndNotifyBlock(BlockPos, LevelChunk,
 * BlockState, BlockState, int, int) exists as World#markAndNotifyBlock(BlockPos, Chunk,
 * IBlockState, IBlockState, int) (no maxUpdateDepth). The onBlockStateChange invoke moved:
 * here notifyBlockUpdate is the INVOKE anchor. TODO(verify): injection point.
 */
@Mixin(World.class)
public class LevelMixin {

    @Inject(method = "markAndNotifyBlock", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;notifyBlockUpdate(Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/block/state/IBlockState;Lnet/minecraft/block/state/IBlockState;I)V"), require = 0)
    private void superchunk$updateHopperOnUpdateSuppression(BlockPos pos, Chunk chunk, IBlockState blockState, IBlockState blockState2, int flags, CallbackInfo ci) {
        HopperHelper.updateHopperOnUpdateSuppression((World) (Object) this, pos, flags, chunk, blockState != blockState2);
    }
}
