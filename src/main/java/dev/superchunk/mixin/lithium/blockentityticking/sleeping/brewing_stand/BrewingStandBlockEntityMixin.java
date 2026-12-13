// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.blockentityticking.sleeping.brewing_stand;

import dev.superchunk.lithium.blockentity.SetChangedHandlingBlockEntity;
import dev.superchunk.lithium.blockentity.SleepingBlockEntity;
import dev.superchunk.mixin.lithium.blockentityticking.sleeping.WrappedBlockEntityTickInvokerAccessor;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntityBrewingStand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// BrewingStandBlockEntity#serverTick(Level,BlockPos,BlockState,entity)
// -> TileEntityBrewingStand#update() (ITickable, no-arg).
// loadAdditional(CompoundTag,HolderLookup) -> readFromNBT(NBTTagCompound).
// setChanged -> markDirty (via SetChangedHandlingBlockEntity).
// 1.12.2 addition: HEAD guard lithium$shouldSkipTick() replaces the
// upstream wrapper swap; brewing checkSleep preserved at HEAD.
@Mixin(TileEntityBrewingStand.class)
public abstract class BrewingStandBlockEntityMixin extends net.minecraft.tileentity.TileEntityLockable implements SleepingBlockEntity, SetChangedHandlingBlockEntity { // q-0263: extend the target's superclass; the mixin AP rejects a mixin extending its own target (same pattern as the 0246 MobMixin fix)

    @Shadow
    private int brewTime;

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
    private void superchunk$checkSleep(CallbackInfo ci) {
        if (this.lithium$shouldSkipTick()) {
            ci.cancel();
            return;
        }
        this.checkSleep(this.getWorld() == null ? null : this.getWorld().getBlockState(this.getPos()));
    }

    private void checkSleep(IBlockState state) {
        if (this.brewTime == 0 && state != null && state.getBlock() == Blocks.BREWING_STAND && this.getWorld() != null) {
            this.lithium$startSleeping();
        }
    }

    @Inject(method = "readFromNBT", at = @At("RETURN"))
    private void superchunk$wakeUpAfterFromTag(NBTTagCompound nbt, CallbackInfo ci) {
        if (this.isSleeping() && this.getWorld() != null && !this.getWorld().isRemote) {
            this.wakeUpNow();
        }
    }

    @Override
    public void lithium$handleSetChanged() {
        if (this.isSleeping() && this.getWorld() != null && !this.getWorld().isRemote) {
            this.wakeUpNow();
        }
    }
}
