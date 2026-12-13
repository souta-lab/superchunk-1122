// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.lithium.hopper;

public class HopperCachingState {

    public enum BlockInventory {
        UNKNOWN, // No information cached
        BLOCK_STATE, // Known to be inventory from block, but not tile entity, only depends on block state
        BLOCK_ENTITY, // Known to be TileEntity inventory without removal tracking capability
        REMOVAL_TRACKING_BLOCK_ENTITY, // Known to be TileEntity inventory with removal tracking capability
        NO_BLOCK_INVENTORY // Known to be a block without hopper interaction (-> interact with entities instead)
    }
}
