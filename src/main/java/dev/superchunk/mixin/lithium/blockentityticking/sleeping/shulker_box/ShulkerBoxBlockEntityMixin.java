// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.blockentityticking.sleeping.shulker_box;

import dev.superchunk.lithium.blockentity.SleepingBlockEntity;
import dev.superchunk.mixin.lithium.blockentityticking.sleeping.WrappedBlockEntityTickInvokerAccessor;
import net.minecraft.tileentity.TileEntityShulkerBox;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// ShulkerBoxBlockEntity#triggerEvent(II)Z -> TileEntityShulkerBox#receiveClientEvent(II)Z.
// updateAnimation(Level,BlockPos,BlockState) -> updateAnimation() (no-arg, protected).
// AnimationStatus/progress/progressOld shadowed with same 1.12.2 names.
// Note: upstream lithium$setTickWrapper here does NOT clear sleepingTicker
// (unlike the other sleeping mixins) - preserved verbatim below.
@Mixin(TileEntityShulkerBox.class)
public class ShulkerBoxBlockEntityMixin implements SleepingBlockEntity {

    @Shadow
    private TileEntityShulkerBox.AnimationStatus animationStatus;
    @Shadow
    private float progress;
    @Shadow
    private float progressOld;

    @Unique
    private WrappedBlockEntityTickInvokerAccessor tickWrapper = null;
    @Unique
    private Runnable sleepingTicker = null;
    @Unique
    private Runnable pendingTicker = null;
    @Unique
    private long sleepUntilTickExclusive = 0L;

    @Override
    public WrappedBlockEntityTickInvokerAccessor lithium$getTickWrapper() {
        return tickWrapper;
    }

    @Override
    public void lithium$setTickWrapper(WrappedBlockEntityTickInvokerAccessor tickWrapper) {
        this.tickWrapper = tickWrapper;
        // upstream quirk preserved: does not clear sleepingTicker
    }

    @Override
    public Runnable lithium$getSleepingTicker() {
        return sleepingTicker;
    }

    @Override
    public void lithium$setSleepingTicker(Runnable sleepingTicker) {
        this.sleepingTicker = sleepingTicker;
    }

    @Override
    public Runnable lithium$getPendingTicker() {
        return pendingTicker;
    }

    @Override
    public void lithium$setPendingTicker(Runnable pendingTicker) {
        this.pendingTicker = pendingTicker;
    }

    @Override
    public long lithium$getSleepUntilTickExclusive() {
        return sleepUntilTickExclusive;
    }

    @Override
    public void lithium$setSleepUntilTickExclusive(long sleepUntilTickExclusive) {
        this.sleepUntilTickExclusive = sleepUntilTickExclusive;
    }

    @Inject(method = "update", at = @At("HEAD"), cancellable = true)
    private void superchunk$guardSleep(CallbackInfo ci) {
        if (this.lithium$shouldSkipTick()) {
            ci.cancel();
        }
    }

    @Inject(method = "receiveClientEvent", at = @At("HEAD"))
    private void superchunk$wakeUpOnSyncedBlockEvent(int type, int data, CallbackInfoReturnable<Boolean> cir) {
        if (this.sleepingTicker != null) {
            this.wakeUpNow();
        }
    }

    @Inject(method = "updateAnimation", at = @At(value = "RETURN"))
    private void superchunk$sleepOnAnimationEnd(CallbackInfo ci) {
        if (this.animationStatus == TileEntityShulkerBox.AnimationStatus.CLOSED
                && this.progressOld == 0.0f && this.progress == 0.0f) {
            this.lithium$startSleeping();
        }
    }
}
