// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.lithium.hopper;

// TODO(verify): LithiumInventory is transcribed by the api/inventory category (assumed package below).
import dev.superchunk.lithium.upstream.api.inventory.LithiumInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.util.NonNullList;

public class InventoryHelper {
    public static LithiumStackList getLithiumStackList(LithiumInventory inventory) {
        NonNullList<ItemStack> stackList = inventory.getInventoryLithium();
        if (stackList instanceof LithiumStackList) { LithiumStackList lithiumStackList = (LithiumStackList) stackList;
            return lithiumStackList;
        }
        return upgradeToLithiumStackList(inventory);
    }

    public static LithiumStackList getLithiumStackListOrNull(LithiumInventory inventory) {
        NonNullList<ItemStack> stackList = inventory.getInventoryLithium();
        if (stackList instanceof LithiumStackList) { LithiumStackList lithiumStackList = (LithiumStackList) stackList;
            return lithiumStackList;
        }
        return null;
    }

    private static LithiumStackList upgradeToLithiumStackList(LithiumInventory inventory) {
        //generate loot to avoid any problems with directly accessing the inventory slots
        inventory.generateLootLithium();
        NonNullList<ItemStack> stackList = inventory.getInventoryLithium();
        LithiumStackList lithiumStackList = new LithiumStackList(stackList, inventory.getInventoryStackLimit());
        inventory.setInventoryLithium(lithiumStackList);
        return lithiumStackList;
    }
}
