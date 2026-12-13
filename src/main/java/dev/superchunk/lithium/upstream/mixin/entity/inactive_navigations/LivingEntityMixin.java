package dev.superchunk.lithium.upstream.mixin.entity.inactive_navigations;

import dev.superchunk.lithium.upstream.common.entity.NavigatingEntity;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// 1.12.2 adaptation: 1.21 LivingEntity.stopRiding() -> Entity.dismountRidingEntity().
// stopRiding does not exist in 1.12.2; dismountRidingEntity is the equivalent hook.
@Mixin(Entity.class)
public class LivingEntityMixin {

    @Inject(method = "dismountRidingEntity", at = @At("RETURN"))
    public void handleStopRiding(CallbackInfo ci) {
        if (this instanceof NavigatingEntity) {
            ((NavigatingEntity) this).lithium$updateNavigationRegistration();
        }
    }
}
