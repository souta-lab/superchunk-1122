package dev.superchunk.lithium.upstream.common.block.entity.inventory_comparator_tracking;

import dev.superchunk.lithium.upstream.common.util.DirectionConstants;
import dev.superchunk.lithium.upstream.common.world.blockentity.BlockEntityGetter;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.inventory.IInventory;
import net.minecraft.world.World;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.block.state.IBlockState;

public class ComparatorTracking {

    public static void notifyNearbyBlockEntitiesAboutNewComparator(World world, BlockPos pos) {
        BlockPos.MutableBlockPos searchPos = new BlockPos.MutableBlockPos();
        for (EnumFacing searchDirection : DirectionConstants.HORIZONTAL) {
            for (int searchOffset = 1; searchOffset <= 2; searchOffset++) {
                searchPos.setPos(pos);
                searchPos.move(searchDirection, searchOffset);
                IBlockState blockState = world.getBlockState(searchPos);
                if (blockState.getBlock().hasTileEntity(blockState)) {
                    TileEntity blockEntity = ((BlockEntityGetter) world).lithium$getLoadedExistingBlockEntity(searchPos);
                    if (blockEntity instanceof IInventory && blockEntity instanceof ComparatorTracker comparatorTracker) {
                        comparatorTracker.lithium$onComparatorAdded(searchDirection, searchOffset);
                    }
                }
            }
        }
    }

    public static boolean findNearbyComparators(World world, BlockPos pos) {
        BlockPos.MutableBlockPos searchPos = new BlockPos.MutableBlockPos();
        for (EnumFacing searchDirection : DirectionConstants.HORIZONTAL) {
            for (int searchOffset = 1; searchOffset <= 2; searchOffset++) {
                searchPos.setPos(pos);
                searchPos.move(searchDirection, searchOffset);
                IBlockState blockState = world.getBlockState(searchPos);
                if (blockState.getBlock() == Blocks.UNPOWERED_COMPARATOR || blockState.getBlock() == Blocks.POWERED_COMPARATOR) {
                    return true;
                }
            }
        }
        return false;
    }
}
