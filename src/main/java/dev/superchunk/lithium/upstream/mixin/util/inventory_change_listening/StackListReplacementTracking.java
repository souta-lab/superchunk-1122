package dev.superchunk.lithium.upstream.mixin.util.inventory_change_listening;

import dev.superchunk.lithium.upstream.common.block.entity.inventory_change_tracking.InventoryChangeTracker;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntityBrewingStand;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntityDispenser;
import net.minecraft.tileentity.TileEntityFurnace;
import net.minecraft.tileentity.TileEntityHopper;
import net.minecraft.tileentity.TileEntityLockable;
import net.minecraft.tileentity.TileEntityShulkerBox;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// 1.12.2 adaptation notes:
// - 1.21 BaseContainerBlockEntity.loadAdditional(CompoundTag, HolderLookup) -> TileEntityLockable.readFromNBT(NBTTagCompound).
// - 1.21 TileEntity.setItems(NonNullList) does not exist in 1.12.2 (inventories are final NonNullList fields
//   populated in readFromNBT, which the lockable base mixin above already covers), so the per-type inner
//   mixins are plain InventoryChangeTracker markers, as for furnace/brewing stand upstream.
// - BarrelBlockEntity does not exist in 1.12.2 (added in 1.14); its inner mixin is dropped.
public class StackListReplacementTracking {

    @Mixin(TileEntityFurnace.class)
    public abstract static class AbstractFurnaceBlockEntityMixin implements InventoryChangeTracker {
        //Handled in TileEntityLockable
    }

    @Mixin(TileEntityBrewingStand.class)
    public abstract static class BrewingStandBlockEntityMixin implements InventoryChangeTracker {
        //Handled in TileEntityLockable
    }

    @Mixin(TileEntityLockable.class)
    public abstract static class BaseContainerBlockEntityMixin {
        @Inject(method = "readFromNBT", at = @At("RETURN"))
        public void readNbtStackListReplacement(NBTTagCompound nbt, CallbackInfo ci) {
            if (this instanceof InventoryChangeTracker) {
                ((InventoryChangeTracker) this).lithium$emitStackListReplaced();
            }
        }
    }

    @Mixin(TileEntityChest.class)
    public abstract static class ChestBlockEntityMixin implements InventoryChangeTracker {
        //Handled in TileEntityLockable
    }

    @Mixin(TileEntityDispenser.class)
    public abstract static class DispenserBlockEntityMixin implements InventoryChangeTracker {
        //Handled in TileEntityLockable
    }

    @Mixin(TileEntityHopper.class)
    public abstract static class HopperBlockEntityMixin implements InventoryChangeTracker {
        //Handled in TileEntityLockable
    }

    @Mixin(TileEntityShulkerBox.class)
    public abstract static class ShulkerBoxBlockEntityMixin implements InventoryChangeTracker {
        //Handled in TileEntityLockable
    }
}
