package dev.superchunk.com.ishland.flowsched.scheduler;

import java.util.concurrent.CompletableFuture;

/**
 * One status in a holder's lifecycle, in ascending ordinal order
 * (upstream {@code com.ishland.flowsched.scheduler.ItemStatus}, adapted).
 *
 * <p>Adaptations from upstream for the 1.12.2 port: the reactive
 * {@code Completable} return type is replaced by
 * {@link CompletableFuture} (RxJava3 is not part of the 1.12.2 /
 * Cleanroom runtime and is not a dependency of this build), and the
 * downgrade hooks are reduced to a single synchronous
 * {@link #downgradeFromThis} that must be cheap and non-blocking (the
 * scheduler runs it under its state lock).
 *
 * @param <K> key type
 * @param <V> item type carried by holders
 * @param <Ctx> scheduler context type, passed to every hook
 */
public interface ItemStatus<K, V, Ctx> {

    @SuppressWarnings("rawtypes")
    KeyStatusPair[] EMPTY_DEPENDENCIES = new KeyStatusPair[0];

    /** All statuses of this lifecycle, indexed by {@link #ordinal()}. */
    ItemStatus<K, V, Ctx>[] getAllStatuses();

    int ordinal();

    /**
     * Stable relative gates shared by all holders of this stage. A slot
     * must map owners injectively to neighbours, never to self. All
     * slotted stages in a scheduler share the same geometry (1..31
     * slots) and require a non-initial status. Negative selects pairs.
     */
    default int dependencySlotCount() { return -1; }
    default K dependencyKey(K owner, int slot) { throw new UnsupportedOperationException(); }
    default int requiredOrdinal(int slot) { throw new UnsupportedOperationException(); }

    default ItemStatus<K, V, Ctx> getPrev() {
        return this.ordinal() > 0 ? this.getAllStatuses()[this.ordinal() - 1] : null;
    }

    default ItemStatus<K, V, Ctx> getNext() {
        ItemStatus<K, V, Ctx>[] all = this.getAllStatuses();
        return this.ordinal() < all.length - 1 ? all[this.ordinal() + 1] : null;
    }

    /**
     * Performs the work that brings {@code holder} from the previous
     * status to this one. Called on a scheduler-dispatched thread
     * (a worker, the main thread for {@link #requiresMainThread()}
     * statuses, or any thread helping a waiter). The returned future
     * completes when the status is reached; implementations in this tree
     * do the work synchronously on the calling thread and return an
     * already-completed future. Throwing (or returning an exceptionally
     * completed future) fails the advancement: tickets targeting a status
     * above the holder's current one are completed exceptionally and the
     * holder stops until a new ticket arrives. Completing exceptionally
     * with {@link StatusAbortException} instead downgrades the holder to
     * the first status and clears its item (the item is gone, e.g. the
     * chunk was unloaded mid-advancement).
     */
    CompletableFuture<Void> upgradeToThis(Ctx context, ItemHolder<K, V, Ctx> holder);

    /**
     * Called when the holder is downgraded past this status back to the
     * first status. Must be cheap, non-blocking and must not throw; the
     * default does nothing. The scheduler clears the holder's item after
     * the hooks of every passed status have run.
     */
    default void downgradeFromThis(Ctx context, ItemHolder<K, V, Ctx> holder) {
    }

    /**
     * True when {@link #upgradeToThis} may only run on the owner's main
     * thread (drained via
     * {@link StatusAdvancingScheduler#drainMainTasks(int)} or by a waiter
     * helping on that thread). Worker threads never execute these.
     */
    default boolean requiresMainThread() {
        return false;
    }

    /**
     * Dependencies that must be satisfied (each named holder at or past
     * the named status) before a holder may advance <em>to this
     * status</em>. Must not contain the holder's own key. Dependencies
     * are gates only: the scheduler never creates demand on a dependency
     * holder (see {@link StatusAdvancingScheduler} class documentation
     * for why the 1.12.2 port differs from upstream here).
     */
    KeyStatusPair<K, V, Ctx>[] getDependencies(ItemHolder<K, V, Ctx> holder);
}
