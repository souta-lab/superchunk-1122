package dev.superchunk.mixin.lithium.hopper;

import net.minecraft.inventory.InventoryLargeChest;
import net.minecraft.world.ILockableContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * 1.12.2 mapping: CompoundContainer(container1/container2) -> InventoryLargeChest(upperChest/lowerChest).
 */
@Mixin(InventoryLargeChest.class)
public interface CompoundContainerAccessor {

    // q-0263: the accessor return type must be the field type itself
    // (ILockableContainer); returning the IInventory supertype made the mixin AP
    // report the target as not locatable.
    @Accessor("upperChest")
    ILockableContainer getFirst();

    @Accessor("lowerChest")
    ILockableContainer getSecond();
}
