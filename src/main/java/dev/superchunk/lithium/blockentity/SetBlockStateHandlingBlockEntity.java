package dev.superchunk.lithium.blockentity;

/**
 * Upstream: hook called when a block entity's cached block state is replaced.
 * 1.12.2 readaptation: TileEntity has no setBlockState(BlockState) cache
 * (the state lives in Chunk storage; TileEntity#getBlockType() derives it
 * from the world). No vanilla call site exists to dispatch from, so this
 * interface is kept as the hook surface only.
 * Note (1.12.2): Chunk#setBlockState is the nearest 1.12.2 dispatch point.
 */
public interface SetBlockStateHandlingBlockEntity {
    default void lithium$handleSetBlockState() {
    }
}
