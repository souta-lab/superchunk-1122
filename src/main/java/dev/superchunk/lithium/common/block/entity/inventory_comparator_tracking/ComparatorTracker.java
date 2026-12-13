package dev.superchunk.lithium.common.block.entity.inventory_comparator_tracking;

import net.minecraft.util.EnumFacing;

public interface ComparatorTracker {
    void lithium$onComparatorAdded(EnumFacing direction, int offset);

    boolean lithium$hasAnyComparatorNearby();
}
