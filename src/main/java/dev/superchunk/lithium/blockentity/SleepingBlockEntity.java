// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.lithium.blockentity;

import dev.superchunk.mixin.lithium.blockentityticking.sleeping.WrappedBlockEntityTickInvokerAccessor;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraft.world.chunk.ITickable;

// 1.21->1.12.2 readaptation (see category brief):
//  - TickingBlockEntity delegate  -> Runnable (the TileEntity's update())
//  - WrappedBlockEntityTickInvokerAccessor tickWrapper -> kept as a slot
//    (always null in 1.12.2: there is no RebindableTickingBlockEntityWrapper
//    to rebind). When it is null, startSleeping()/setTicker() operate
//    directly on the sleeping/pending ticker slots, and each sleeping
//    TileEntity mixin guards its update() with lithium$shouldSkipTick().
//  - Level#getGameTime() -> World#getTotalWorldTime()
//  - SleepUntilTime re-evaluation is kept via the pending-ticker slot +
//    sleepUntilTickExclusive (see lithium$shouldSkipTick / sleepOnlyCurrentTick).
public interface SleepingBlockEntity {
    Runnable SLEEPING_BLOCK_ENTITY_TICKER = new Runnable() {
        public void run() {
        }
    };

    WrappedBlockEntityTickInvokerAccessor lithium$getTickWrapper();

    void lithium$setTickWrapper(WrappedBlockEntityTickInvokerAccessor tickWrapper);

    Runnable lithium$getSleepingTicker();

    void lithium$setSleepingTicker(Runnable sleepingTicker);

    // 1.12.2 additions: pending (SleepUntilTime) delegate + wake tick.
    Runnable lithium$getPendingTicker();

    void lithium$setPendingTicker(Runnable pendingTicker);

    long lithium$getSleepUntilTickExclusive();

    void lithium$setSleepUntilTickExclusive(long sleepUntilTickExclusive);

    default boolean lithium$startSleeping() {
        if (this.isSleeping()) {
            return false;
        }

        WrappedBlockEntityTickInvokerAccessor tickWrapper = this.lithium$getTickWrapper();
        if (tickWrapper != null) {
            this.lithium$setSleepingTicker(tickWrapper.getWrapped());
            tickWrapper.callSetWrapped(SleepingBlockEntity.SLEEPING_BLOCK_ENTITY_TICKER);
            return true;
        }
        // 1.12.2 fallback: no wrapper exists; the delegate is update() itself,
        // skipped by the mixin's HEAD guard while sleepingTicker != null.
        this.lithium$setSleepingTicker(new Runnable() {
            public void run() {
                if (SleepingBlockEntity.this instanceof ITickable) {
                    ((ITickable) SleepingBlockEntity.this).update();
                }
            }
        });
        return true;
    }

    default void sleepOnlyCurrentTick() {
        Runnable sleepingTicker = this.lithium$getSleepingTicker();
        WrappedBlockEntityTickInvokerAccessor tickWrapper = this.lithium$getTickWrapper();
        if (sleepingTicker == null && tickWrapper != null) {
            sleepingTicker = tickWrapper.getWrapped();
        }
        if (sleepingTicker == null && tickWrapper == null) {
            // 1.12.2: delegate is update() itself (see lithium$startSleeping).
            sleepingTicker = new Runnable() {
                public void run() {
                    if (SleepingBlockEntity.this instanceof ITickable) {
                        ((ITickable) SleepingBlockEntity.this).update();
                    }
                }
            };
        }
        World world = ((TileEntity) this).getWorld();
        long until = (world == null ? 0L : world.getTotalWorldTime() + 1L);
        if (tickWrapper != null) {
            tickWrapper.callSetWrapped(new SleepUntilTimeBlockEntityTickInvoker((TileEntity) this, until, sleepingTicker));
        } else {
            this.lithium$setPendingTicker(new SleepUntilTimeBlockEntityTickInvoker((TileEntity) this, until, sleepingTicker));
            this.lithium$setSleepUntilTickExclusive(until);
        }
        this.lithium$setSleepingTicker(null);
    }

    default void wakeUpNow() {
        Runnable sleepingTicker = this.lithium$getSleepingTicker();
        if (sleepingTicker == null) {
            // 1.12.2: also drop a pending SleepUntilTime delegate, if any.
            if (this.lithium$getPendingTicker() != null) {
                this.lithium$setPendingTicker(null);
                this.lithium$setSleepUntilTickExclusive(0L);
            }
            return;
        }
        this.setTicker(sleepingTicker);
        this.lithium$setSleepingTicker(null);
    }

    default void setTicker(Runnable delegate) {
        WrappedBlockEntityTickInvokerAccessor tickWrapper = this.lithium$getTickWrapper();
        if (tickWrapper != null) {
            tickWrapper.callSetWrapped(delegate);
            return;
        }
        // 1.12.2: no wrapper to rebind; waking == clearing the sleeping slot.
        this.lithium$setSleepingTicker(null);
        this.lithium$setPendingTicker(null);
        this.lithium$setSleepUntilTickExclusive(0L);
    }

    default boolean isSleeping() {
        return this.lithium$getSleepingTicker() != null;
    }

    // 1.12.2 World#updateEntities replacement for the upstream wrapper swap:
    // true while update() must be skipped. A pending SleepUntilTime delegate
    // is re-evaluated here (game-time check preserved from
    // SleepUntilTimeBlockEntityTickInvoker#tick).
    default boolean lithium$shouldSkipTick() {
        Runnable pending = this.lithium$getPendingTicker();
        if (pending != null) {
            World world = ((TileEntity) this).getWorld();
            long tickTime = (world == null ? 0L : world.getTotalWorldTime());
            if (tickTime >= this.lithium$getSleepUntilTickExclusive()) {
                Runnable delegate = pending;
                this.lithium$setPendingTicker(null);
                this.lithium$setSleepUntilTickExclusive(0L);
                this.setTicker(delegate);
                return false;
            }
            return true;
        }
        return this.isSleeping();
    }
}
