package dev.superchunk.mixin.lithium.blockentityticking.sleeping;

/**
 * Plain slot interface matching upstream Lithium's {@code SleepingBlockEntity}
 * ticker-wrapper shape. 1.12.2 calls {@code ITickable#update()} directly without
 * a {@code RebindableTickingBlockEntityWrapper}, so implementations leave this null.
 */
public interface WrappedBlockEntityTickInvokerAccessor {
    void callSetWrapped(Runnable wrapped);

    Runnable getWrapped();
}
