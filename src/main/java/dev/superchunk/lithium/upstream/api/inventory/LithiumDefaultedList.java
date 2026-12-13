package dev.superchunk.lithium.upstream.api.inventory;

import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;

public interface LithiumDefaultedList {
    /**
     * Call this method when the behavior of
     * {@link net.minecraft.world.IInventory#canPlaceItem(int, ItemStack)}
     * {@link net.minecraft.world.WorldlyContainer#canPlaceItemThroughFace(int, ItemStack, EnumFacing)}
     * {@link net.minecraft.world.WorldlyContainer#canTakeItemThroughFace(int, ItemStack, EnumFacing)}
     * or similar functionality changed.
     * This method will not need to be called if this change in behavior is triggered by a change of the stack list contents.
     */
    void changedInteractionConditions();
}
