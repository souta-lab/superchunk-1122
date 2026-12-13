// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.blockentityticking.sleeping.furnace;

import dev.superchunk.lithium.blockentity.SetChangedHandlingBlockEntity;
import dev.superchunk.lithium.blockentity.SleepingBlockEntity;
import dev.superchunk.mixin.lithium.blockentityticking.sleeping.WrappedBlockEntityTickInvokerAccessor;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntityFurnace;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// AbstractFurnaceBlockEntity#serverTick -> TileEntityFurnace#update().
// isLit() -> isBurning() (furnaceBurnTime > 0); cookingProgress -> cookTime.
// Blast furnace/smoker have no 1.12.2 equivalent (only Blocks.FURN beside
// the separate LIT_FURNACE block, which has furnaceBurnTime > 0 anyway).
// loadAdditional -> readFromNBT; setChanged -> markDirty.
// TODO(verify): TileEntityFurnace is the smelting base in 1.12.2; there is
// no AbstractFurnaceBlockEntity hierarchy to split blast/smoker from.
@Mixin(TileEntityFurnace.class)
public abstract class AbstractFurnaceBlockEntityMixin extends net.minecraft.tileentity.TileEntityLockable implements SleepingBlockEntity, SetChangedHandlingBlockEntity { // q-0263: extend the target's superclass (mixin AP rejects extending the target itself)

    @org.spongepowered.asm.mixin.Shadow
    public abstract boolean isBurning();

    @Shadow
    private int cookTime;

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
    private void superchunk$checkSleep(CallbackInfo ci) {
        IBlockState state = this.getWorld() == null ? null : this.getWorld().getBlockState(this.getPos());
        this.checkSleep(state);
    }

    private void checkSleep(IBlockState state) {
        if (!this.isBurning() && this.cookTime == 0 && state != null
                && (state.getBlock() == Blocks.FURNACE) && this.getWorld() != null) {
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
