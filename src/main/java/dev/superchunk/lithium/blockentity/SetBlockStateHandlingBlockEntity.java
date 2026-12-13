// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.lithium.blockentity;

/**
 * Upstream: hook called when a block entity's cached block state is replaced.
 * 1.12.2 readaptation: TileEntity has no setBlockState(BlockState) cache
 * (the state lives in Chunk storage; TileEntity#getBlockType() derives it
 * from the world). No vanilla call site exists to dispatch from, so this
 * interface is kept as the hook surface only.
 * TODO(verify): Chunk#setBlockState is the nearest 1.12.2 dispatch point.
 */
public interface SetBlockStateHandlingBlockEntity {
    default void lithium$handleSetBlockState() {
    }
}
