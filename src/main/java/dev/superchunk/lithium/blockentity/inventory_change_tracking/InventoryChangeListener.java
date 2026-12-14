package dev.superchunk.lithium.blockentity.inventory_change_tracking;

import net.minecraft.inventory.IInventory;

// 1.21 Container -> 1.12.2 IInventory.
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
