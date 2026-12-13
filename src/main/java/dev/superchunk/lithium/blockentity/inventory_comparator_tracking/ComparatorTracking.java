// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.lithium.blockentity.inventory_comparator_tracking;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.IInventory;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;

// 1.21->1.12.2: Level->World, Direction->EnumFacing, BlockState->IBlockState,
// EntityBlock/hasBlockEntity -> Block#hasTileEntity(state),
// BlockEntityGetter#lithium$getLoadedExistingBlockEntity ->
// Chunk#getTileEntity(pos, CHECK) (World#getTileEntity would CREATE the TE).
// DirectionConstants.HORIZONTAL inlined (no such class in wt-tick245 yet).
// TODO(verify): BlockEntityGetter equivalent / loaded-check semantics.
public class ComparatorTracking {

    private static final EnumFacing[] HORIZONTAL = new EnumFacing[] {
            EnumFacing.WEST, EnumFacing.EAST, EnumFacing.NORTH, EnumFacing.SOUTH
    };

    public static void notifyNearbyBlockEntitiesAboutNewComparator(World world, BlockPos pos) {
        for (EnumFacing searchDirection : HORIZONTAL) {
            for (int searchOffset = 1; searchOffset <= 2; searchOffset++) {
                BlockPos searchPos = new BlockPos(
                        pos.getX() + searchDirection.getXOffset() * searchOffset,
                        pos.getY() + searchDirection.getYOffset() * searchOffset,
                        pos.getZ() + searchDirection.getZOffset() * searchOffset);
                IBlockState blockState = world.getBlockState(searchPos);
                if (blockState.getBlock().hasTileEntity(blockState)) {
                    TileEntity blockEntity = lithium$getLoadedExistingBlockEntity(world, searchPos);
                    if (blockEntity instanceof IInventory && blockEntity instanceof ComparatorTracker) {
                        ((ComparatorTracker) blockEntity).lithium$onComparatorAdded(searchDirection, searchOffset);
                    }
                }
            }
        }
    }

    public static boolean findNearbyComparators(World world, BlockPos pos) {
        for (EnumFacing searchDirection : HORIZONTAL) {
            for (int searchOffset = 1; searchOffset <= 2; searchOffset++) {
                BlockPos searchPos = new BlockPos(
                        pos.getX() + searchDirection.getXOffset() * searchOffset,
                        pos.getY() + searchDirection.getYOffset() * searchOffset,
                        pos.getZ() + searchDirection.getZOffset() * searchOffset);
                IBlockState blockState = world.getBlockState(searchPos);
                Block block = blockState.getBlock();
                // 1.21 Blocks.COMPARATOR -> 1.12.2 UNPOWERED/POWERED_COMPARATOR.
                if (block == Blocks.UNPOWERED_COMPARATOR || block == Blocks.POWERED_COMPARATOR) {
                    return true;
                }
            }
        }
        return false;
    }

    // Substitute for upstream BlockEntityGetter#lithium$getLoadedExistingBlockEntity:
    // CHECK creation mode never creates a TileEntity.
    private static TileEntity lithium$getLoadedExistingBlockEntity(World world, BlockPos pos) {
        Chunk chunk = world.getChunk(pos);
        if (chunk == null) {
            return null;
        }
        return chunk.getTileEntity(pos, Chunk.EnumCreateEntityType.CHECK);
    }
}
