package dev.superchunk.lithium.upstream.mixin.entity.fast_hand_swing;

import net.minecraft.entity.EntityLivingBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// 1.12.2 adaptation: 1.21 fields swinging/swingTime and updateSwingTime() ->
// isSwingInProgress/swingProgressInt and updateArmSwingProgress() in EntityLivingBase.
@Mixin(EntityLivingBase.class)
public abstract class LivingEntityMixin {
    @Shadow
    public boolean isSwingInProgress;

    @Shadow
    public int swingProgressInt;

    @Inject(
            method = "updateArmSwingProgress",
            at = @At("HEAD"),
            cancellable = true
    )
    private void skipGetDuration(CallbackInfo ci) {
        if (!this.isSwingInProgress && this.swingProgressInt == 0) {
            ci.cancel();
        }
    }
}
