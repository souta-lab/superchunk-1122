package dev.superchunk.lithium.upstream.common.block.entity.inventory_change_tracking;

import net.minecraft.inventory.IInventory;

public interface InventoryChangeListener {

    void lithium$handleInventoryContentModified(IInventory inventory);

    void lithium$handleInventoryRemoved(IInventory inventory);

    /**
     * Propagates an update (comparator added in inventory range)
     *
     * @param inventory the inventory the update is coming from
     * @return Whether the listener unsubscribes due to this update
     */
    boolean lithium$handleComparatorAdded(IInventory inventory);
}
