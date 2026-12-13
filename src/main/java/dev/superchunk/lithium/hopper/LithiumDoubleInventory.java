// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.lithium.hopper;

// 1.12.2 mapping: CompoundContainer -> InventoryLargeChest(String, ILockableContainer, ILockableContainer);
// Container -> IInventory; Direction -> EnumFacing. fastutil ReferenceOpenHashSet is not bundled with 1.12.2,
// replaced by an identity set (Collections.newSetFromMap(new IdentityHashMap<>())). The ctor passes name "".
import dev.superchunk.lithium.upstream.api.inventory.LithiumInventory;
import dev.superchunk.lithium.upstream.common.block.entity.inventory_change_tracking.InventoryChangeEmitter;
import dev.superchunk.lithium.upstream.common.block.entity.inventory_change_tracking.InventoryChangeListener;
import dev.superchunk.lithium.upstream.common.block.entity.inventory_change_tracking.InventoryChangeTracker;
import dev.superchunk.lithium.upstream.common.block.entity.inventory_comparator_tracking.ComparatorTracker;
import dev.superchunk.mixin.lithium.hopper.CompoundContainerAccessor;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryLargeChest;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.NonNullList;
import net.minecraft.item.ItemStack;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

public class LithiumDoubleInventory extends InventoryLargeChest implements LithiumInventory, InventoryChangeTracker, InventoryChangeEmitter, InventoryChangeListener, ComparatorTracker {

    private final LithiumInventory first;
    private final LithiumInventory second;

    private LithiumStackList doubleStackList;

    //upstream: ReferenceOpenHashSet (fastutil, not in 1.12.2) -> identity set
    Set<InventoryChangeListener> inventoryChangeListeners = null;
    Set<InventoryChangeListener> inventoryHandlingTypeListeners = null;

    private static Set<InventoryChangeListener> newIdentitySet() {
        return Collections.newSetFromMap(new IdentityHashMap<InventoryChangeListener, Boolean>());
    }

    /**
     * Same semantics as upstream: returns the single active LithiumDoubleInventory for the pair
     * until {@code lithium$emitRemoved()} is called.
     */
    public static LithiumDoubleInventory getLithiumInventory(InventoryLargeChest doubleInventory) {
        IInventory vanillaFirst = ((CompoundContainerAccessor) doubleInventory).getFirst();
        IInventory vanillaSecond = ((CompoundContainerAccessor) doubleInventory).getSecond();
        if (vanillaFirst != vanillaSecond && vanillaFirst instanceof LithiumInventory && vanillaSecond instanceof LithiumInventory) { LithiumInventory first = (LithiumInventory) vanillaFirst; LithiumInventory second = (LithiumInventory) vanillaSecond;
            LithiumDoubleInventory newDoubleInventory = new LithiumDoubleInventory(first, second);
            LithiumDoubleStackList doubleStackList = LithiumDoubleStackList.getOrCreate(
                    newDoubleInventory,
                    InventoryHelper.getLithiumStackList(first),
                    InventoryHelper.getLithiumStackList(second),
                    newDoubleInventory.getMaxStackSize()
            );
            newDoubleInventory.doubleStackList = doubleStackList;
            return doubleStackList.doubleInventory;
        }
        return null;
    }

    private LithiumDoubleInventory(LithiumInventory first, LithiumInventory second) {
        super("", (net.minecraft.inventory.ILockableContainer) first, (net.minecraft.inventory.ILockableContainer) second);
        this.first = first;
        this.second = second;
    }

    @Override
    public void lithium$emitContentModified() {
        Set<InventoryChangeListener> inventoryChangeListeners = this.inventoryChangeListeners;
        if (inventoryChangeListeners != null) {
            for (InventoryChangeListener inventoryChangeListener : inventoryChangeListeners) {
                inventoryChangeListener.lithium$handleInventoryContentModified(this);
            }
            inventoryChangeListeners.clear();
        }
    }

    @Override
    public void lithium$emitStackListReplaced() {
        this.invalidateChangeListening();
    }

    @Override
    public void lithium$emitRemoved() {
        this.invalidateChangeListening();
    }

    private void invalidateChangeListening() {
        Set<InventoryChangeListener> listeners = this.inventoryHandlingTypeListeners;
        this.inventoryHandlingTypeListeners = null;
        if (listeners != null && !listeners.isEmpty()) {
            listeners.forEach(listener -> listener.lithium$handleInventoryRemoved(this));
            listeners.clear();
            this.inventoryHandlingTypeListeners = listeners;
        }

        if (this.inventoryChangeListeners != null) {
            this.inventoryChangeListeners.clear();
        }

        ((InventoryChangeTracker) this.first).stopListenForMajorInventoryChanges(this);
        ((InventoryChangeTracker) this.second).stopListenForMajorInventoryChanges(this);

        LithiumStackList lithiumStackList = this.doubleStackList;
        if (lithiumStackList != null) {
            lithiumStackList.removeInventoryModificationCallback(this);
        }
    }

    @Override
    public void lithium$emitFirstComparatorAdded() {
        Set<InventoryChangeListener> inventoryChangeListeners = this.inventoryChangeListeners;
        if (inventoryChangeListeners != null && !inventoryChangeListeners.isEmpty()) {
            inventoryChangeListeners.removeIf(inventoryChangeListener -> inventoryChangeListener.lithium$handleComparatorAdded(this));
        }
    }

    @Override
    public void lithium$forwardContentChangeOnce(InventoryChangeListener inventoryChangeListener, LithiumStackList stackList) {
        if (this.inventoryChangeListeners == null) {
            this.inventoryChangeListeners = newIdentitySet();
        }
        if (this.inventoryChangeListeners.isEmpty()) {
            ((InventoryChangeTracker) this.first).listenForContentChangesOnce(InventoryHelper.getLithiumStackList(this.first), this);
            ((InventoryChangeTracker) this.second).listenForContentChangesOnce(InventoryHelper.getLithiumStackList(this.second), this);
        }
        this.inventoryChangeListeners.add(inventoryChangeListener);
    }

    @Override
    public void lithium$forwardMajorInventoryChanges(InventoryChangeListener inventoryChangeListener) {
        if (this.inventoryHandlingTypeListeners == null) {
            this.inventoryHandlingTypeListeners = newIdentitySet();
        }
        if (this.inventoryHandlingTypeListeners.isEmpty()) {
            ((InventoryChangeTracker) this.first).listenForMajorInventoryChanges(this);
            ((InventoryChangeTracker) this.second).listenForMajorInventoryChanges(this);
        }
        this.inventoryHandlingTypeListeners.add(inventoryChangeListener);
    }

    @Override
    public void lithium$stopForwardingMajorInventoryChanges(InventoryChangeListener inventoryChangeListener) {
        if (this.inventoryHandlingTypeListeners != null) {
            this.inventoryHandlingTypeListeners.remove(inventoryChangeListener);
            if (this.inventoryHandlingTypeListeners.isEmpty()) {
                ((InventoryChangeTracker) this.first).stopListenForMajorInventoryChanges(this);
                ((InventoryChangeTracker) this.second).stopListenForMajorInventoryChanges(this);
            }
        }
    }

    @Override
    public NonNullList<ItemStack> getInventoryLithium() {
        return this.doubleStackList;
    }

    @Override
    public void setInventoryLithium(NonNullList<ItemStack> inventory) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void lithium$handleInventoryContentModified(IInventory inventory) {
        this.lithium$emitContentModified();
    }

    @Override
    public void lithium$handleInventoryRemoved(IInventory inventory) {
        this.lithium$emitRemoved();
    }

    @Override
    public boolean lithium$handleComparatorAdded(IInventory inventory) {
        this.lithium$emitFirstComparatorAdded();
        return this.inventoryChangeListeners.isEmpty();
    }

    @Override
    public void lithium$onComparatorAdded(EnumFacing direction, int offset) {
        throw new UnsupportedOperationException("Call onComparatorAdded(EnumFacing direction, int offset) on the inventory half only!");
    }

    @Override
    public boolean lithium$hasAnyComparatorNearby() {
        return ((ComparatorTracker) this.first).lithium$hasAnyComparatorNearby() || ((ComparatorTracker) this.second).lithium$hasAnyComparatorNearby();
    }
}
