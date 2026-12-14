package dev.superchunk.lithium.blockentity.inventory_change_tracking;

import dev.superchunk.lithium.hopper.LithiumStackList;

// Note (1.12.2): LithiumStackList owned by category A (common/hopper), as upstream.
public interface InventoryChangeTracker extends InventoryChangeEmitter {
    default void listenForContentChangesOnce(LithiumStackList stackList, InventoryChangeListener inventoryChangeListener) {
        this.lithium$forwardContentChangeOnce(inventoryChangeListener, stackList);
    }

    default void listenForMajorInventoryChanges(InventoryChangeListener inventoryChangeListener) {
        this.lithium$forwardMajorInventoryChanges(inventoryChangeListener);
    }

    default void stopListenForMajorInventoryChanges(InventoryChangeListener inventoryChangeListener) {
        this.lithium$stopForwardingMajorInventoryChanges(inventoryChangeListener);
    }
}
