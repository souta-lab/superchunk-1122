// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
// NO 1.12.2 EQUIVALENT: ComposterBlock and its inner container classes do not exist in 1.12.2 (added 1.14).
package dev.superchunk.mixin.lithium.hopper;

import dev.superchunk.lithium.hopper.BlockStateOnlyInventory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 1.21 targeted ComposterBlock$InputContainer/EmptyContainer/OutputContainer. 1.12.2 has no
 * composter block at all (added 1.14). NO EQUIVALENT; original logic kept in comments.
 * The setChanged dirty-reset fix also has no target.
 */
// original (1.21):
// @Mixin(targets = "net/minecraft/world/level/block/ComposterBlock$InputContainer")
// static abstract class ComposterBlockComposterInventoryMixin implements BlockStateOnlyInventory {
//     @Shadow private boolean changed;
//     @Inject(method = "setChanged", at = @At(value = "INVOKE", target = "...ComposterBlock$InputContainer;removeItemNoUpdate(I)..."))
//     private void resetDirty(CallbackInfo ci) { this.changed = false; }
// }
// @Mixin(targets = "...ComposterBlock$EmptyContainer") static abstract class ComposterBlockDummyInventoryMixin implements BlockStateOnlyInventory {}
// @Mixin(targets = "...ComposterBlock$OutputContainer") static abstract class ComposterBlockFullComposterInventoryMixin implements BlockStateOnlyInventory {}
public abstract class ComposterMixin {

    @Mixin(targets = "net/minecraft/block/Block")
    static abstract class ComposterBlockComposterInventoryMixin implements BlockStateOnlyInventory {
        // original: @Shadow private boolean changed; + @Inject resetDirty - no 1.12.2 target (see header comment)
    }

    @Mixin(targets = "net/minecraft/block/Block")
    static abstract class ComposterBlockDummyInventoryMixin implements BlockStateOnlyInventory {
    }

    @Mixin(targets = "net/minecraft/block/Block")
    static abstract class ComposterBlockFullComposterInventoryMixin implements BlockStateOnlyInventory {
    }
}
