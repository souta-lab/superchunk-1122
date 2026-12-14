// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
// 1.12.2 mapping: NonNullList ctor (List delegate, default) exists in 1.12.2 (net.minecraft.util.NonNullList,
// delegate field "delegate" via NonNullListAccessor in mixin/lithium/hopper); Container->IInventory;
// BlockEntity->TileEntity/setChanged->markDirty; Mth->MathHelper. ChangePublisher/ChangeSubscriber and
// InventoryChangeTracker are not in this category (change-tracking category); 1.12.2 ItemStack count mutation
// does not notify subscribers by itself, so occupied/full counters rely on set()/add()/remove() paths only - TODO(verify).
package dev.superchunk.lithium.hopper;

import dev.superchunk.lithium.api.inventory.LithiumDefaultedList;
import dev.superchunk.lithium.common.block.entity.inventory_change_tracking.InventoryChangeTracker;
import dev.superchunk.lithium.common.util.change_tracking.ChangePublisher;
import dev.superchunk.lithium.common.util.change_tracking.ChangeSubscriber;
import dev.superchunk.mixin.lithium.hopper.NonNullListAccessor;
import net.minecraft.util.NonNullList;
import net.minecraft.util.math.MathHelper;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;

public class LithiumStackList extends NonNullList<ItemStack> implements LithiumDefaultedList, ChangeSubscriber.CountChangeSubscriber<ItemStack> {
    final int maxCountPerStack;

    protected int cachedSignalStrength;
    private ComparatorUpdatePattern cachedComparatorUpdatePattern;

    private boolean signalStrengthOverride;
    private boolean trackingAllStacks = true;

    private long modCount;
    private int occupiedSlots;
    private int fullSlots;

    LithiumDoubleStackList parent; //only used for double chests

    InventoryChangeTracker nextInventoryModificationCallback;

    public LithiumStackList(NonNullList<ItemStack> original, int maxCountPerStack) {
        //noinspection unchecked
        super(((NonNullListAccessor<ItemStack>) original).getDelegate(), ItemStack.EMPTY);
        this.maxCountPerStack = maxCountPerStack;

        this.cachedSignalStrength = -1;
        this.cachedComparatorUpdatePattern = null;
        this.modCount = 0;
        this.signalStrengthOverride = false;

        this.occupiedSlots = 0;
        this.fullSlots = 0;
        this.trackingAllStacks = true;
        int size = this.size();
        for (int i = 0; i < size; i++) {
            ItemStack stack = this.get(i);
            if (!stack.isEmpty()) {
                this.occupiedSlots++;
                if (stack.getMaxStackSize() <= stack.getCount()) {
                    this.fullSlots++;
                }
                this.subscribeStack(stack, i);
            }
        }

        this.nextInventoryModificationCallback = null;
    }

    public LithiumStackList(int maxCountPerStack) {
        super(null, ItemStack.EMPTY);
        this.maxCountPerStack = maxCountPerStack;
        this.cachedSignalStrength = -1;
        this.nextInventoryModificationCallback = null;
    }
    public long getModCount() {
        return this.modCount;
    }

    public void changedALot() {
        this.changed();

        //fix the slot mapping of all stacks in the inventory
        //fix occupied/full slot counters
        this.occupiedSlots = 0;
        this.fullSlots = 0;
        this.trackingAllStacks = true;
        int size = this.size();
        //noinspection ForLoopReplaceableByForEach
        for (int i = 0; i < size; i++) {
            ItemStack stack = this.get(i);
            if (!stack.isEmpty()) {
                this.occupiedSlots++;
                if (stack.getMaxStackSize() <= stack.getCount()) {
                    this.fullSlots++;
                }
                this.unsubscribeStack(stack);
            }
        }
        for (int i = 0; i < size; i++) {
            ItemStack stack = this.get(i);
            if (!stack.isEmpty()) {
                this.subscribeStack(stack, i);
            }
        }

    }

    /**
     * Method that must be invoked before or after a change of the inventory to update important values. If done too
     * early or too late, behavior might be incorrect.
     */
    public void changed() {
        this.cachedSignalStrength = -1;
        this.cachedComparatorUpdatePattern = null;
        this.modCount++;

        InventoryChangeTracker inventoryModificationCallback = this.nextInventoryModificationCallback;
        if (inventoryModificationCallback != null) {
            this.nextInventoryModificationCallback = null;
            inventoryModificationCallback.lithium$emitContentModified();
        }
    }

    @Override
    public ItemStack set(int index, ItemStack element) {
        ItemStack previous = super.set(index, element);

        //Handle vanilla's item stack resurrection in HopperBlockEntity extract(Hopper hopper, Inventory inventory, int slot, Direction side):
        // Item stacks are set to 0 items, then back to 1. Then inventory.set(index, element) is called.
        // At this point, the LithiumStackList unsubscribed from the stack when it reached 0.
        // Handle: If the previous == element, and the stack is not subscribed, we handle it as if an empty stack was replaced.
        if (previous == element && !element.isEmpty()) {
            boolean subscribed = this.isStackSubscribedWithData(previous, index);
            if (!subscribed) {
                previous = ItemStack.EMPTY;
            }
        }

        if (previous != element) {
            if (!previous.isEmpty()) {
                this.unsubscribeStackWithData(previous, index);
            }
            if (!element.isEmpty()) {
                this.subscribeStack(element, index);
            }

            this.occupiedSlots += (previous.isEmpty() ? 1 : 0) - (element.isEmpty() ? 1 : 0);
            this.fullSlots += (element.getCount() >= element.getMaxStackSize() ? 1 : 0) - (previous.getCount() >= previous.getMaxStackSize() ? 1 : 0);
            this.changed();
        }

        return previous;
    }

    @Override
    public void add(int slot, ItemStack element) {
        super.add(slot, element);
        if (!element.isEmpty()) {
            this.subscribeStack(element, this.indexOf(element));
        }
        this.changedALot();
    }

    @Override
    public ItemStack remove(int index) {
        ItemStack previous = super.remove(index);
        if (!previous.isEmpty()) {
            this.unsubscribeStackWithData(previous, index);
        }
        this.changedALot();
        return previous;
    }

    @Override
    public void clear() {
        int size = this.size();
        for (int i = 0; i < size; i++) {
            ItemStack stack = this.get(i);
            if (!stack.isEmpty()) {
                this.unsubscribeStackWithData(stack, i);
            }
        }
        super.clear();
        this.changedALot();
    }

    public boolean hasSignalStrengthOverride() {
        return this.signalStrengthOverride;
    }

    public int getSignalStrength(IInventory inventory) {
        if (this.signalStrengthOverride) {
            return 0;
        }
        if (!this.trackingAllStacks) {
            return this.calculateSignalStrength(inventory.getSizeInventory());
        }
        int signalStrength = this.cachedSignalStrength;
        if (signalStrength == -1) {
            return this.cachedSignalStrength = this.calculateSignalStrength(inventory.getSizeInventory());
        }
        return signalStrength;
    }

    /**
     * [VanillaCopy] {@link net.minecraft.inventory.Container#calcRedstoneFromInventory(IInventory)}
     *
     * @return the signal strength for this inventory
     */
    int calculateSignalStrength(int inventorySize) {
        int i = 0;
        float f = 0.0F;

        inventorySize = Math.min(inventorySize, this.size());
        for (int j = 0; j < inventorySize; ++j) {
            ItemStack itemStack = this.get(j);
            if (!itemStack.isEmpty()) {
                f += (float) itemStack.getCount() / (float) Math.min(this.maxCountPerStack, itemStack.getMaxStackSize());
                ++i;
            }
        }

        f /= (float) inventorySize;
        return MathHelper.floor(f * 14.0F) + (i > 0 ? 1 : 0);
    }

    public void setReducedSignalStrengthOverride() {
        this.signalStrengthOverride = true;
    }

    public void clearSignalStrengthOverride() {
        this.signalStrengthOverride = false;
    }


    /**
     * @param masterStackList the stacklist of the inventory that comparators read from (double inventory for double chests)
     * @param inventory       the blockentity / inventory that this stacklist is inside
     */
    public void runComparatorUpdatePatternOnFailedExtract(LithiumStackList masterStackList, IInventory inventory) {
        if (inventory instanceof TileEntity) {
            if (this.cachedComparatorUpdatePattern == null) {
                this.cachedComparatorUpdatePattern = HopperHelper.determineComparatorUpdatePattern(inventory, masterStackList);
            }
            this.cachedComparatorUpdatePattern.apply((TileEntity) inventory, masterStackList);
        }
    }

    public boolean maybeSendsComparatorUpdatesOnFailedExtract() {
        return this.cachedComparatorUpdatePattern == null || this.cachedComparatorUpdatePattern != ComparatorUpdatePattern.NO_UPDATE;
    }

    public int getOccupiedSlots() {
        return this.occupiedSlots;
    }

    public int getFullSlots() {
        return this.fullSlots;
    }

    @Override
    public void changedInteractionConditions() {
        this.changed();
    }


    /**
     * Links the stack list to the corresponding block entity to propagate the next inventory change
     */
    public void setNextInventoryModificationCallback(@Nonnull InventoryChangeTracker nextInventoryModificationCallback) {
        if (this.nextInventoryModificationCallback != null && this.nextInventoryModificationCallback != nextInventoryModificationCallback) {
            this.nextInventoryModificationCallback.emitCallbackReplaced();
        }
        this.nextInventoryModificationCallback = nextInventoryModificationCallback;
    }

    public void removeInventoryModificationCallback(@Nonnull InventoryChangeTracker inventoryModificationCallback) {
        if (this.nextInventoryModificationCallback != null && this.nextInventoryModificationCallback == inventoryModificationCallback) {
            this.nextInventoryModificationCallback = null;
        }
    }

    @Override
    public void lithium$notify(@Nullable ItemStack publisher, int subscriberData) {
        //Item component changes: LithiumStackList does not care about this
    }

    @Override
    public void lithium$forceUnsubscribe(ItemStack publisher, int subscriberData) {
        throw new UnsupportedOperationException("Cannot force unsubscribe on a LithiumStackList!");
    }

    @Override
    public void lithium$notifyCount(ItemStack stack, int index, int newCount) {
        assert stack ==  this.get(index);
        int count = stack.getCount();
        if (newCount <= 0) {
            this.unsubscribeStackWithData(stack, index);
        }
        int maxCount = stack.getMaxStackSize();
        this.occupiedSlots -= newCount <= 0 ? 1 : 0;
        this.fullSlots += (newCount >= maxCount ? 1 : 0) - (count >= maxCount ? 1 : 0);

        this.changed();
    }

    @SuppressWarnings("unchecked")
    private void subscribeStack(ItemStack stack, int index) {
        if ((Object) stack instanceof ChangePublisher) {
            ((ChangePublisher<ItemStack>) (Object) stack).lithium$subscribe(this, index);
        } else {
            this.trackingAllStacks = false;
        }
    }

    @SuppressWarnings("unchecked")
    private void unsubscribeStack(ItemStack stack) {
        if ((Object) stack instanceof ChangePublisher) {
            ((ChangePublisher<ItemStack>) (Object) stack).lithium$unsubscribe(this);
        }
    }

    @SuppressWarnings("unchecked")
    private void unsubscribeStackWithData(ItemStack stack, int index) {
        if ((Object) stack instanceof ChangePublisher) {
            ((ChangePublisher<ItemStack>) (Object) stack).lithium$unsubscribeWithData(this, index);
        }
    }

    @SuppressWarnings("unchecked")
    private boolean isStackSubscribedWithData(ItemStack stack, int index) {
        if ((Object) stack instanceof ChangePublisher) {
            return ((ChangePublisher<ItemStack>) (Object) stack).lithium$isSubscribedWithData(this, index);
        }
        return true;
    }
}
