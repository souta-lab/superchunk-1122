// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.hopper;

import dev.superchunk.lithium.upstream.api.inventory.LithiumInventory;
import net.minecraft.entity.item.EntityMinecartContainer;
import net.minecraft.item.ItemStack;
// (no TileEntityBarrel in 1.12.2 - barrel added 1.14)
import net.minecraft.tileentity.TileEntityBrewingStand;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntityDispenser;
import net.minecraft.tileentity.TileEntityFurnace;
import net.minecraft.tileentity.TileEntityHopper;
import net.minecraft.tileentity.TileEntityShulkerBox;
import net.minecraft.util.NonNullList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

// 1.12.2 field-name mapping (verified against 1.12.2 sources):
//  AbstractFurnaceBlockEntity.items      -> TileEntityFurnace.furnaceItemStacks
//  BarrelBlockEntity.items               -> TileEntityBarrel: NO EQUIVALENT (barrel added 1.14; 1.12.2 has none) - dropped, see below
//  BrewingStandBlockEntity.items         -> TileEntityBrewingStand.brewingItemStacks
//  ChestBlockEntity.items                -> TileEntityChest.chestContents
//  DispenserBlockEntity.items            -> TileEntityDispenser.stacks (also TileEntityDropper inherits it)
//  HopperBlockEntity.items               -> TileEntityHopper.inventory
//  ShulkerBoxBlockEntity.itemStacks      -> TileEntityShulkerBox.items
//  AbstractMinecartContainer.itemStacks  -> EntityMinecartContainer.minecartContainerItems
// NOTE: TileEntityLockableLoot#getItems() already exposes the list on chest/hopper/shulker/barrel-analogues;
// the accessors below keep upstream's direct-field shape for the stack-list upgrade path.
public class InventoryAccessors {

    @Mixin(TileEntityFurnace.class)
    public abstract static class AbstractFurnaceBlockEntityMixin implements LithiumInventory {
        @Accessor("furnaceItemStacks")
        public abstract NonNullList<ItemStack> getInventoryLithium();

        @Accessor("furnaceItemStacks")
        public abstract void setInventoryLithium(NonNullList<ItemStack> inventory);
    }

    // BarrelBlockEntity: NO 1.12.2 EQUIVALENT - barrels were added in 1.14; there is no
    // TileEntityBarrel in 1.12.2. Original upstream inner class:
    //   @Mixin(BarrelBlockEntity.class) ... @Accessor("items") get/setInventoryLithium
    // (intentionally omitted; nothing to target)

    @Mixin(TileEntityBrewingStand.class)
    public abstract static class BrewingStandBlockEntityMixin implements LithiumInventory {
        @Override
        @Accessor("brewingItemStacks")
        public abstract NonNullList<ItemStack> getInventoryLithium();

        @Override
        @Accessor("brewingItemStacks")
        public abstract void setInventoryLithium(NonNullList<ItemStack> inventory);
    }

    @Mixin(TileEntityChest.class)
    public abstract static class ChestBlockEntityMixin implements LithiumInventory {
        @Override
        @Accessor("chestContents")
        public abstract NonNullList<ItemStack> getInventoryLithium();

        @Override
        @Accessor("chestContents")
        public abstract void setInventoryLithium(NonNullList<ItemStack> inventory);
    }

    @Mixin(TileEntityDispenser.class)
    public abstract static class DispenserBlockEntityMixin implements LithiumInventory {
        @Override
        @Accessor("stacks")
        public abstract NonNullList<ItemStack> getInventoryLithium();

        @Override
        @Accessor("stacks")
        public abstract void setInventoryLithium(NonNullList<ItemStack> inventory);
    }

    @Mixin(TileEntityHopper.class)
    public abstract static class HopperBlockEntityMixin implements LithiumInventory {
        @Override
        @Accessor("inventory")
        public abstract NonNullList<ItemStack> getInventoryLithium();

        @Override
        @Accessor("inventory")
        public abstract void setInventoryLithium(NonNullList<ItemStack> inventory);
    }

    @Mixin(TileEntityShulkerBox.class)
    public abstract static class ShulkerBoxBlockEntityMixin implements LithiumInventory {
        @Override
        @Accessor("items")
        public abstract NonNullList<ItemStack> getInventoryLithium();

        @Override
        @Accessor("items")
        public abstract void setInventoryLithium(NonNullList<ItemStack> inventory);
    }

    @Mixin(EntityMinecartContainer.class)
    public abstract static class AbstractMinecartContainerMixin implements LithiumInventory {
        @Override
        @Accessor("minecartContainerItems")
        public abstract NonNullList<ItemStack> getInventoryLithium();

        @Override
        @Accessor("minecartContainerItems")
        public abstract void setInventoryLithium(NonNullList<ItemStack> inventory);
    }

}
