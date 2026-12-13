// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.hopper;

import dev.superchunk.lithium.upstream.api.inventory.LithiumCooldownReceivingInventory;
import dev.superchunk.lithium.upstream.api.inventory.LithiumTransferConditionInventory;
import net.minecraft.inventory.IInventory;
import org.spongepowered.asm.mixin.Mixin;

/** 1.12.2 mapping: Container (interface) -> IInventory. */
@Mixin(IInventory.class)
public interface ContainerMixin extends LithiumCooldownReceivingInventory, LithiumTransferConditionInventory {
}
