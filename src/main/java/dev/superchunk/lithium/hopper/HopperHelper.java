// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.lithium.hopper;

// TODO(verify): LithiumTransferConditionInventory / LithiumInventory etc. are transcribed by the
// api/inventory category; package dev.superchunk.lithium.upstream.api.inventory (q-0263: unified to the 0246 branch placement).
import dev.superchunk.lithium.upstream.api.inventory.LithiumTransferConditionInventory;
import net.minecraft.block.Block;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.ISidedInventory;
import net.minecraft.inventory.InventoryLargeChest;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityHopper;
import net.minecraft.tileentity.TileEntityLockable;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;

import javax.annotation.Nullable;
import java.util.Map;

/**
 * 1.12.2 mapping: Container -> IInventory, WorldlyContainer -> ISidedInventory,
 * Direction -> EnumFacing, BlockEntity -> TileEntity (BaseContainerBlockEntity -> TileEntityLockable),
 * getContainerSize -> getSizeInventory, canPlaceItem -> isItemValidForSlot,
 * canPlaceItemThroughFace -> canInsertItem, canTakeItemThroughFace -> canExtractItem,
 * LevelChunk -> Chunk ({@code Chunk#getTileEntityMap()}), getMaxStackSize (inventory) ->
 * getInventoryStackLimit, isSameItemSameComponents -> ItemStack#isItemEqual (item+meta+NBT, count ignored).
 * TileEntityHopper#update/updateHopper itself owns suck-in/transfer/cooldown in 1.12.2, so the
 * upstream static helpers are called from the TileEntityHopper mixin at those points.
 */
public class HopperHelper {

    public static boolean tryMoveSingleItem(IInventory to, ItemStack stack, @Nullable EnumFacing fromDirection) {
        ItemStack transferChecker;
        if (((LithiumTransferConditionInventory) to).lithium$itemInsertionTestRequiresStackSize1()) {
            transferChecker = stack.copy();
            transferChecker.setCount(1);
        } else {
            transferChecker = stack;
        }

        ISidedInventory toSided = to instanceof ISidedInventory ? ((ISidedInventory) to) : null;
        if (toSided != null && fromDirection != null) {
            int[] slots = toSided.getSlotsForFace(fromDirection);

            for (int slotIndex = 0; slotIndex < slots.length; ++slotIndex) {
                if (tryMoveSingleItem(to, toSided, stack, transferChecker, slots[slotIndex], fromDirection)) {
                    return true; //caller needs to take the item from the original inventory and call to.markDirty()
                }
            }
        } else {
            int j = to.getSizeInventory();
            for (int slot = 0; slot < j; ++slot) {
                if (tryMoveSingleItem(to, toSided, stack, transferChecker, slot, fromDirection)) {
                    return true; //caller needs to take the item from the original inventory and call to.markDirty()
                }
            }
        }
        return false;
    }

    public static boolean tryMoveSingleItem(IInventory to, @Nullable ISidedInventory toSided, ItemStack transferStack, ItemStack transferChecker, int targetSlot, @Nullable EnumFacing fromDirection) {
        ItemStack toStack = to.getStackInSlot(targetSlot);
        if (to.isItemValidForSlot(targetSlot, transferChecker) && (toSided == null || toSided.canInsertItem(targetSlot, transferChecker, fromDirection))) {
            int toCount;
            if (toStack.isEmpty()) {
                ItemStack singleItem = transferStack.splitStack(1);
                to.setInventorySlotContents(targetSlot, singleItem);
                return true; //caller needs to call to.markDirty()
            } else if (toStack.getMaxStackSize() > (toCount = toStack.getCount()) && to.getInventoryStackLimit() > toCount && toStack.isItemEqual(transferStack)) {
                transferStack.shrink(1);
                toStack.grow(1);
                return true; //caller needs to call to.markDirty()
            }
        }
        return false;
    }

    private static int calculateReducedSignalStrength(float contentWeight, int inventorySize, int inventoryMaxCountPerStack, int numOccupiedSlots, int itemStackCount, int itemStackMaxCount) {
        int maxStackSize = Math.min(inventoryMaxCountPerStack, itemStackMaxCount);
        int newNumOccupiedSlots = numOccupiedSlots - (itemStackCount == 1 ? 1 : 0);
        float newContentWeight = contentWeight - (1f / (float) maxStackSize);
        newContentWeight /= (float) inventorySize;
        return MathHelper.floor(newContentWeight * 14.0F) + (newNumOccupiedSlots > 0 ? 1 : 0);
    }

    public static ComparatorUpdatePattern determineComparatorUpdatePattern(IInventory from, LithiumStackList fromStackList) {
        if ((from instanceof TileEntityHopper) || !(from instanceof TileEntityLockable)) {
            return ComparatorUpdatePattern.NO_UPDATE;
        }
        float contentWeight = 0f;
        int numOccupiedSlots = 0;

        for (int j = 0; j < from.getSizeInventory(); ++j) {
            ItemStack itemStack = from.getStackInSlot(j);
            if (!itemStack.isEmpty()) {
                int maxStackSize = Math.min(from.getInventoryStackLimit(), itemStack.getMaxStackSize());
                contentWeight += itemStack.getCount() / (float) maxStackSize;
                ++numOccupiedSlots;
            }
        }
        float f = contentWeight;
        f /= (float) from.getSizeInventory();
        int originalSignalStrength = MathHelper.floor(f * 14.0F) + (numOccupiedSlots > 0 ? 1 : 0);

        ComparatorUpdatePattern updatePattern = ComparatorUpdatePattern.NO_UPDATE;
        int[] availableSlots = from instanceof ISidedInventory ? ((ISidedInventory) from).getSlotsForFace(EnumFacing.DOWN) : null;
        ISidedInventory sidedInventory = from instanceof ISidedInventory ? (ISidedInventory) from : null;
        int fromSize = availableSlots != null ? availableSlots.length : from.getSizeInventory();
        for (int i = 0; i < fromSize; i++) {
            int fromSlot = availableSlots != null ? availableSlots[i] : i;
            ItemStack itemStack = fromStackList.get(fromSlot);
            if (!itemStack.isEmpty() && (sidedInventory == null || sidedInventory.canExtractItem(fromSlot, itemStack, EnumFacing.DOWN))) {
                int newSignalStrength = calculateReducedSignalStrength(contentWeight, from.getSizeInventory(), from.getInventoryStackLimit(), numOccupiedSlots, itemStack.getCount(), itemStack.getMaxStackSize());
                if (newSignalStrength != originalSignalStrength) {
                    updatePattern = updatePattern.thenDecrementUpdateIncrementUpdate();
                } else {
                    updatePattern = updatePattern.thenUpdate();
                }
                if (!updatePattern.isChainable()) {
                    break;
                }
            }
        }
        return updatePattern;
    }

    public static IInventory replaceDoubleInventory(IInventory blockInventory) {
        if (blockInventory instanceof InventoryLargeChest) { InventoryLargeChest doubleInventory = (InventoryLargeChest) blockInventory;
            InventoryLargeChest lithiumDoubleInventory = LithiumDoubleInventory.getLithiumInventory(doubleInventory);
            if (lithiumDoubleInventory != null) {
                return lithiumDoubleInventory;
            }
        }
        return blockInventory;
    }

    public static void updateHopperOnUpdateSuppression(World world, BlockPos pos, int flags, Chunk worldChunk, boolean stateChange) {
        if ((flags & 1) == 0 && stateChange) { // 1.12.2 adaptation (q-0263): flag bit 1 == 1.21 Block.UPDATE_NEIGHBORS
            //No block updates were sent. We need to update nearby hoppers to avoid outdated inventory caches being used.
            // TODO(verify): upstream used WorldHelper.areNeighborsWithinSameChunk + BlockEntityGetter.
            // 1.12.2: Chunk#getTileEntityMap() when the world chunk is known, else World#getTileEntity.
            Map<BlockPos, TileEntity> blockEntities = worldChunk != null ? worldChunk.getTileEntityMap() : null;
            for (EnumFacing direction : EnumFacing.values()) {
                BlockPos offsetPos = pos.offset(direction);
                TileEntity hopper = blockEntities != null ? blockEntities.get(offsetPos) : world.getTileEntity(offsetPos);
                if (hopper instanceof UpdateReceiver) { UpdateReceiver updateReceiver = (UpdateReceiver) hopper;
                    updateReceiver.lithium$invalidateCacheOnNeighborUpdate(direction == EnumFacing.DOWN);
                }
            }
        }
    }
}
