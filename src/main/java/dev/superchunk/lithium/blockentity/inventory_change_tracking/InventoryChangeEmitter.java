package dev.superchunk.lithium.blockentity.inventory_change_tracking;

import dev.superchunk.lithium.hopper.LithiumStackList;

// Note (1.12.2): dev.superchunk.lithium.hopper.LithiumStackList is owned by
// category A (common/hopper); this file only references it, as upstream does.
public interface InventoryChangeEmitter {
    void lithium$emitStackListReplaced();

    void lithium$emitRemoved();

    void lithium$emitContentModified();

    void lithium$emitFirstComparatorAdded();

    void lithium$forwardContentChangeOnce(InventoryChangeListener inventoryChangeListener, LithiumStackList stackList);

    void lithium$forwardMajorInventoryChanges(InventoryChangeListener inventoryChangeListener);

    void lithium$stopForwardingMajorInventoryChanges(InventoryChangeListener inventoryChangeListener);

    default void emitCallbackReplaced() {
        this.lithium$emitRemoved();
    }
}
