// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.blockentityticking.sleeping;

import dev.superchunk.lithium.blockentity.SetChangedHandlingBlockEntity;
import net.minecraft.tileentity.TileEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// 1.21 BlockEntity#setChanged() -> 1.12.2 TileEntity#markDirty().
@Mixin(TileEntity.class)
public class BlockEntityMixin implements SetChangedHandlingBlockEntity {

    @Inject(method = "markDirty", at = @At("RETURN"))
    private void superchunk$handleSetChanged(CallbackInfo ci) {
        this.lithium$handleSetChanged();
    }
}
