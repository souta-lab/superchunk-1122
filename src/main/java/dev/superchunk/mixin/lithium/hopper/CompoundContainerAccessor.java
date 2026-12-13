// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.hopper;

import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryLargeChest;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * 1.12.2 mapping: CompoundContainer(container1/container2) -> InventoryLargeChest(upperChest/lowerChest).
 */
@Mixin(InventoryLargeChest.class)
public interface CompoundContainerAccessor {

    @Accessor("upperChest")
    IInventory getFirst();

    @Accessor("lowerChest")
    IInventory getSecond();
}
