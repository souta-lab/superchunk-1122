// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.hopper;

import dev.superchunk.lithium.upstream.api.inventory.LithiumInventory;
import dev.superchunk.lithium.hopper.InventoryHelper;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.IInventory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 1.12.2 mapping: AbstractContainerMenu#getRedstoneSignalFromContainer(Container)
 * -> Container#calcRedstoneFromInventory(IInventory) (static). Injection point kept at the
 * first getSizeInventory() call inside it, returning the cached LithiumStackList signal strength.
 * TODO(verify): injection point (INVOKE ordinal 0 on getSizeInventory).
 */
@Mixin(Container.class)
public abstract class AbstractContainerMenuMixin {
    @Inject(method = "calcRedstoneFromInventory", at = @At(value = "INVOKE", target = "Lnet/minecraft/inventory/IInventory;getSizeInventory()I", ordinal = 0), cancellable = true, require = 0)
    private static void superchunk$getFastOutputStrength(IInventory inventory, CallbackInfoReturnable<Integer> cir) {
        if (inventory instanceof LithiumInventory) { LithiumInventory optimizedInventory = (LithiumInventory) inventory;
            cir.setReturnValue(InventoryHelper.getLithiumStackList(optimizedInventory).getSignalStrength(inventory));
        }
    }
}
