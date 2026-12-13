// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
// NO 1.12.2 EQUIVALENT: ChiseledBookShelfBlockEntity does not exist in 1.12.2 (added 1.20).
package dev.superchunk.mixin.lithium.hopper;

import dev.superchunk.lithium.upstream.api.inventory.LithiumTransferConditionInventory;
import net.minecraft.tileentity.TileEntity;
import org.spongepowered.asm.mixin.Mixin;

/**
 * 1.21 targeted ChiseledBookShelfBlockEntity (1.20+). 1.12.2 has no chiseled bookshelf block/tile
 * entity (bookshelf is a plain block, not an inventory). NO EQUIVALENT; original logic kept below.
 */
// original (1.21):
// @Mixin(ChiseledBookShelfBlockEntity.class)
// public class ChiseledBookShelfBlockEntityMixin implements LithiumTransferConditionInventory {
//     @Override public boolean lithium$itemInsertionTestRequiresStackSize1() { return true; }
// }
@Mixin(TileEntity.class)
public class ChiseledBookShelfBlockEntityMixin implements LithiumTransferConditionInventory {

    @Override
    public boolean lithium$itemInsertionTestRequiresStackSize1() {
        return true;
    }
}
