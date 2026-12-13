// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
// DISPOSITION (partial-prod lane, 2026-12-13): stays unregistered on purpose.
// The interface default of lithium$handleShapeUpdate is a no-op; its only
// meaningful override consumer is BlockHopper, and HopperBlockMixin already
// drives that handler from BlockHopper.neighborChanged. Registering this
// forwarder would additionally drive the hopper path from onNeighborChange
// with approximated arguments (no incoming newState exists on the 1.12.2
// hook) and attach a no-op interface to every Block. The upstream semantics
// (hopper cache invalidation on neighbour/shape updates) are wired through
// HopperBlockMixin; this file is the non-portable general form.
package dev.superchunk.mixin.lithium.hopper;

import dev.superchunk.lithium.upstream.common.block.entity.ShapeUpdateHandlingBlockBehaviour;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 1.12.2 mapping: BlockBehaviour#updateShape has no direct equivalent. The 1.12.2 shape/neighbor
 * notification surface is Block#onNeighborChange(IBlockAccess, BlockPos, BlockPos) (Forge) and
 * Block#neighborChanged(IBlockState, World, BlockPos, Block, BlockPos). Upstream forwards shape
 * updates to ShapeUpdateHandlingBlockBehaviour#lithium$handleShapeUpdate; here the injection is
 * kept on onNeighborChange with a TODO(verify) - argument mapping differs (no newState).
 * TODO(verify): injection point.
 */
@Mixin(Block.class)
public class BlockBehaviourMixin implements ShapeUpdateHandlingBlockBehaviour {

    // q-0263: onNeighborChange is a Forge-added method (no SRG mapping exists for
    // it), hence remap = false; it returns void in 1.12.2, hence CallbackInfo.
    @Inject(method = "onNeighborChange", at = @At("HEAD"), require = 0, remap = false)
    private void superchunk$notifyOnShapeUpdate(IBlockAccess world, BlockPos pos, BlockPos neighborPos, CallbackInfo ci) {
        // upstream: this.lithium$handleShapeUpdate(world, myBlockState, myPos, posFrom, newState)
        // myBlockState/newState unavailable on this 1.12.2 hook; re-wire in the shape-update category.
        EnumFacing facing = null; // TODO(verify): derive from pos/neighborPos
        this.lithium$handleShapeUpdate(world, world.getBlockState(pos), pos, neighborPos, world.getBlockState(pos));
    }
}
