// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.blockentityticking.sleeping.hopper;

import dev.superchunk.lithium.blockentity.SleepingBlockEntity;
import dev.superchunk.mixin.lithium.blockentityticking.sleeping.WrappedBlockEntityTickInvokerAccessor;
import net.minecraft.block.BlockHopper;
import net.minecraft.tileentity.TileEntityHopper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// HopperBlockEntity#tryMoveItems(Level,...,BooleanSupplier)Z RETURN ordinal 2
// -> TileEntityHopper#update() RETURN (updateHopper()/transfer logic folded
// into update in 1.12.2). HopperBlock.ENABLED property ->
// BlockHopper.isEnabled(getBlockMetadata()).
// isOnCooldown() -> isOnTransferCooldown(); setCooldown(I) ->
// setTransferCooldown(int): 7-tick transfer cooldown value preserved.
// tickedGameTime field exists with the same name/type in 1.12.2.
// TODO(verify): ordinal/RETURN point in update() corresponding to upstream
// tryMoveItems RETURN ordinal 2; wake-on-setTransferCooldown HEAD preserved.
@Mixin(TileEntityHopper.class)
public abstract class HopperBlockEntityMixin extends net.minecraft.tileentity.TileEntityLockableLoot implements SleepingBlockEntity { // q-0263: extend the target's superclass (mixin AP rejects extending the target itself)

    @Shadow
    private long tickedGameTime;

    @Shadow
    abstract boolean isOnTransferCooldown();

    private WrappedBlockEntityTickInvokerAccessor tickWrapper = null;
    private Runnable sleepingTicker = null;
    private Runnable pendingTicker = null;
    private long sleepUntilTickExclusive = 0L;

    @Override
    public WrappedBlockEntityTickInvokerAccessor lithium$getTickWrapper() {
        return tickWrapper;
    }

    @Override
    public void lithium$setTickWrapper(WrappedBlockEntityTickInvokerAccessor tickWrapper) {
        this.tickWrapper = tickWrapper;
        this.lithium$setSleepingTicker(null);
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

    @Inject(method = "update", at = @At("RETURN"))
    private void superchunk$sleepIfNoCooldownAndLocked(CallbackInfo ci) {
        if (!this.isOnTransferCooldown() && !this.isSleeping()
                && !BlockHopper.isEnabled(this.getBlockMetadata())) {
            this.lithium$startSleeping();
        }
    }

    @Override
    public boolean lithium$startSleeping() {
        if (this.isSleeping()) {
            return false;
        }

        WrappedBlockEntityTickInvokerAccessor tickWrapper = this.lithium$getTickWrapper();
        if (tickWrapper != null) {
            this.lithium$setSleepingTicker(tickWrapper.getWrapped());
            tickWrapper.callSetWrapped(SleepingBlockEntity.SLEEPING_BLOCK_ENTITY_TICKER);
            this.tickedGameTime = Long.MAX_VALUE;
            return true;
        }
        // 1.12.2 fallback (no wrapper): same tickedGameTime side effect.
        boolean started = SleepingBlockEntity.super.lithium$startSleeping();
        if (started) {
            this.tickedGameTime = Long.MAX_VALUE;
        }
        return started;
    }

    @Inject(method = "setTransferCooldown", at = @At("HEAD"))
    private void superchunk$wakeUpOnCooldownSet(int transferCooldown, CallbackInfo ci) {
        if (transferCooldown == 7) {
            if (this.tickedGameTime == Long.MAX_VALUE) {
                this.sleepOnlyCurrentTick();
            } else {
                this.wakeUpNow();
            }
        } else if (transferCooldown > 0 && this.sleepingTicker != null) {
            this.wakeUpNow();
        }
    }
}
