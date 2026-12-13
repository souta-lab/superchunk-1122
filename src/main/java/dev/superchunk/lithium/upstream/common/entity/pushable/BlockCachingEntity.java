package dev.superchunk.lithium.upstream.common.entity.pushable;

import net.minecraft.block.state.IBlockState;

public interface BlockCachingEntity {

    default void lithium$OnBlockCacheDeleted() {

    }

    default void lithium$OnBlockCacheSet(IBlockState newState) {

    }

    default void lithium$SetClimbingMobCachingSectionUpdateBehavior(boolean listening) {
        throw new UnsupportedOperationException();
    }

    IBlockState lithium$getCachedFeetBlockState();
}