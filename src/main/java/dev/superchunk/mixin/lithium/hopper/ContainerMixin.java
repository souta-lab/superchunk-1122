package dev.superchunk.mixin.lithium.hopper;

import dev.superchunk.lithium.api.inventory.LithiumCooldownReceivingInventory;
import dev.superchunk.lithium.api.inventory.LithiumTransferConditionInventory;
import net.minecraft.inventory.IInventory;
import org.spongepowered.asm.mixin.Mixin;

/** 1.12.2 mapping: Container (interface) -> IInventory. */
@Mixin(IInventory.class)
public interface ContainerMixin extends LithiumCooldownReceivingInventory, LithiumTransferConditionInventory {
}
