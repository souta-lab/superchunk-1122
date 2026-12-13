package dev.superchunk.lithium.upstream.common.block;

import net.minecraft.block.state.IBlockState;

public interface BlockCountingSection {
    boolean lithium$mayContainAny(TrackedBlockStatePredicate trackedBlockStatePredicate);

    void lithium$trackBlockStateChange(IBlockState newState, IBlockState oldState);

    /**
     * SuperChunk compact-ids bulk write support: exactly equivalent to calling
     * {@link #lithium$trackBlockStateChange(IBlockState, IBlockState)} {@code count}
     * times with the same {@code (newState, oldState)} pair. The mixin implementation
     * applies the count arithmetically (one pass over the changed flag bits) instead
     * of per-block; this default is the semantic reference/fallback.
     */
    default void lithium$trackBlockStateChangeBulk(IBlockState newState, IBlockState oldState, int count) {
        for (int i = 0; i < count; i++) {
            lithium$trackBlockStateChange(newState, oldState);
        }
    }
}
