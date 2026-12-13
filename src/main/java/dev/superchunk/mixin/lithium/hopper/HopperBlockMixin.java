// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.hopper;

import dev.superchunk.lithium.upstream.common.block.entity.ShapeUpdateHandlingBlockBehaviour;
import dev.superchunk.lithium.hopper.UpdateReceiver;
import net.minecraft.block.Block;
import net.minecraft.block.BlockHopper;
import net.minecraft.block.state.IBlockState;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 1.12.2 mapping: HopperBlock -> BlockHopper; neighborChanged(IBlockState, World, BlockPos, Block, BlockPos)
 * exists with that signature; BlockEntityGetter#lithium$getLoadedExistingBlockEntity ->
 * World#getTileEntity (TODO(verify): 1.12.2 getTileEntity creates/returns only loaded entries for
 * CHECK semantics - Chunk#getTileEntity(pos, CHECK) is the closer equivalent; World#getTileEntity is kept).
 * ShapeUpdateHandlingBlockBehaviour: 1.21 updateShape has no 1.12.2 equivalent (see BlockBehaviourMixin);
 * lithium$handleShapeUpdate is retained but only driven from neighborChanged here.
 * onPlace -> BlockHopper#onBlockPlacedBy (no checkPoweredState call; updateState runs via neighborChanged).
 */
@Mixin(BlockHopper.class)
public abstract class HopperBlockMixin extends Block implements ShapeUpdateHandlingBlockBehaviour {

    protected HopperBlockMixin() {
        super(net.minecraft.block.material.Material.IRON);
    }

    @Override
    public void lithium$handleShapeUpdate(net.minecraft.world.IBlockAccess levelReader, IBlockState myBlockState, BlockPos myPos, BlockPos posFrom, IBlockState newState) {
        //invalidate cache when the block above/front changes state (upstream: WorldlyContainerHolder blocks e.g. composters)
        // TODO(verify): upstream tested WorldlyContainerHolder; 1.12.2 analogue is a block whose
        // tile entity at posFrom is an IInventory for the new state.
        if (!((World) levelReader).isRemote && ((World) levelReader).getTileEntity(posFrom) instanceof net.minecraft.inventory.IInventory) {
            this.updateHopper(levelReader, myBlockState, myPos, posFrom);
        }
        // TODO(verify): upstream tested `newState.getBlock() instanceof WorldlyContainerHolder`;
        // 1.12.2 has no WorldlyContainerHolder (ISidedInventory via TileEntity is the analogue).
    }

    @Inject(method = "neighborChanged", at = @At("HEAD"))
    private void superchunk$updateBlockEntity(IBlockState blockState, World world, BlockPos myPos, Block block, BlockPos blockPos2, CallbackInfo ci) {
        //invalidate cache when the block is replaced
        if (!world.isRemote) {
            TileEntity hopper = world.getTileEntity(myPos); // TODO(verify): loaded-only lookup
            if (hopper instanceof UpdateReceiver) { UpdateReceiver updateReceiver = (UpdateReceiver) hopper;
                updateReceiver.lithium$invalidateCacheOnUndirectedNeighborUpdate();
            }
        }
    }

    private void updateHopper(net.minecraft.world.IBlockAccess world, IBlockState myBlockState, BlockPos myPos, BlockPos posFrom) {
        EnumFacing facing = myBlockState.getValue(BlockHopper.FACING);
        boolean above = posFrom.getY() == myPos.getY() + 1;
        if (above || posFrom.getX() == myPos.getX() + facing.getXOffset() && posFrom.getY() == myPos.getY() + facing.getYOffset() && posFrom.getZ() == myPos.getZ() + facing.getZOffset()) {
            TileEntity hopper = ((World) world).getTileEntity(myPos); // TODO(verify): loaded-only lookup
            if (hopper instanceof UpdateReceiver) { UpdateReceiver updateReceiver = (UpdateReceiver) hopper;
                updateReceiver.lithium$invalidateCacheOnNeighborUpdate(above);
            }
        }
    }

    // upstream injected into onPlace after HopperBlock#checkPoweredState(world,pos,state) to invalidate
    // caches of nearby hoppers when placing an update-suppressed hopper. 1.12.2 BlockHopper has no
    // checkPoweredState; the closest hook is onBlockPlacedBy. Kept as HEAD inject with TODO(verify).
    @Inject(method = "onBlockPlacedBy", at = @At("TAIL"), require = 0)
    private void superchunk$workAroundVanillaUpdateSuppression(World world, BlockPos pos, IBlockState state, net.minecraft.entity.EntityLivingBase placer, net.minecraft.item.ItemStack stack, CallbackInfo ci) {
        //invalidate caches of nearby hoppers when placing an update suppressed hopper
        if (world.getBlockState(pos) != state) {
            for (EnumFacing direction : EnumFacing.values()) {
                TileEntity hopper = world.getTileEntity(pos.offset(direction)); // TODO(verify): loaded-only lookup
                if (hopper instanceof UpdateReceiver) { UpdateReceiver updateReceiver = (UpdateReceiver) hopper;
                    updateReceiver.lithium$invalidateCacheOnNeighborUpdate(direction == EnumFacing.DOWN);
                }
            }
        }
    }
}
