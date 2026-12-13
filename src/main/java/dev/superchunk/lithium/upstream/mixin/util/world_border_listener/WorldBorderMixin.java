package dev.superchunk.lithium.upstream.mixin.util.world_border_listener;

import dev.superchunk.lithium.upstream.common.world.listeners.WorldBorderListenerOnce;
import dev.superchunk.lithium.upstream.common.world.listeners.WorldBorderPositionListenerMulti;
import net.minecraft.world.border.IBorderListener;
import net.minecraft.world.border.WorldBorder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// 1.12.2 adaptation notes:
// - BorderChangeListener -> net.minecraft.world.border.IBorderListener.
// - WorldBorder.BorderExtent (and its update() wrap in tick) does not exist in 1.12.2;
//   border area changes are delivered through IBorderListener callbacks
//   (onSizeChanged/onCenterChanged/...), which the multi-listener forwards, so the
//   extent-replacement wrap is dropped.
@Mixin(WorldBorder.class)
public abstract class WorldBorderMixin {
    @Shadow
    public abstract void addListener(IBorderListener listener);

    @Unique
    private final WorldBorderPositionListenerMulti worldBorderPositionListenerMulti = new WorldBorderPositionListenerMulti();

    @Inject(
            method = "<init>",
            at = @At("RETURN")
    )
    private void registerSimpleWorldBorderListenerMulti(CallbackInfo ci) {
        this.addListener(this.worldBorderPositionListenerMulti);
    }

    @Inject(
            method = "addListener",
            at = @At("HEAD"),
            cancellable = true
    )
    private void addSimpleListenerOnce(IBorderListener listener, CallbackInfo ci) {
        if (listener instanceof WorldBorderListenerOnce) {
            ci.cancel();
            this.worldBorderPositionListenerMulti.add((WorldBorderListenerOnce) listener);
        }
    }
}
