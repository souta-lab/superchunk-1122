// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.lithium.hopper;

import net.minecraft.util.EnumFacing;

public interface UpdateReceiver {
    void lithium$invalidateCacheOnNeighborUpdate(boolean above);

    void lithium$invalidateCacheOnUndirectedNeighborUpdate();

    void lithium$invalidateCacheOnNeighborUpdate(EnumFacing fromDirection);
}
