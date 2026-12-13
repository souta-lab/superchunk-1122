package dev.superchunk.lithium.upstream.common.block.entity;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.block.state.IBlockState;

public interface ShapeUpdateHandlingBlockBehaviour {

    default void lithium$handleShapeUpdate(LevelReader world, IBlockState myBlockState, BlockPos myPos, BlockPos posFrom, IBlockState newState) {
    }

}
