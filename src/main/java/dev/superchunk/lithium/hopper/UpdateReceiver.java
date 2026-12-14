package dev.superchunk.lithium.hopper;

import net.minecraft.util.EnumFacing;

public interface UpdateReceiver {
    void lithium$invalidateCacheOnNeighborUpdate(boolean above);

    void lithium$invalidateCacheOnUndirectedNeighborUpdate();

    void lithium$invalidateCacheOnNeighborUpdate(EnumFacing fromDirection);
}
