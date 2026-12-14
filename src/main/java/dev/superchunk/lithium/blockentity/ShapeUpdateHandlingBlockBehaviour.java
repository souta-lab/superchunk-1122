package dev.superchunk.lithium.blockentity;

import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

// Note (1.12.2): upstream LevelReader/BlockState -> 1.12.2 World/IBlockState.
// 1.12.2 has no BlockBehaviour#neighborChanged shape-update dispatch with
// (fromPos,newState) in this form; nearest points are Block#onNeighborChange
// / World#updateNeighbors. Kept as hook surface with 1.12.2 types.
public interface ShapeUpdateHandlingBlockBehaviour {

    default void lithium$handleShapeUpdate(World world, IBlockState myBlockState, BlockPos myPos, BlockPos posFrom, IBlockState newState) {
    }

}
