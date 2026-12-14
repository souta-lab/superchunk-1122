package dev.superchunk.lithium.blockentity.inventory_comparator_tracking;

import net.minecraft.util.EnumFacing;

// 1.21 Direction -> 1.12.2 EnumFacing.
public interface ComparatorTracker {
    void lithium$onComparatorAdded(EnumFacing direction, int offset);

    boolean lithium$hasAnyComparatorNearby();
}
