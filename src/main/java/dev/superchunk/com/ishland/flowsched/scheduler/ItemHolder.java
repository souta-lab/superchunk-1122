package dev.superchunk.com.ishland.flowsched.scheduler;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The tracked state of one item in a {@link StatusAdvancingScheduler}
 * (upstream {@code com.ishland.flowsched.scheduler.ItemHolder},
 * adapted): its key, the item itself, the status it has reached, and
 * the tickets demanding further advancement.
 *
 * <p>Mutable scheduling fields are guarded by the owning scheduler's
 * state lock; {@link #getStatus()} and {@link #getItem()} are volatile /
 * atomic reads safe from any thread.
 */
public final class ItemHolder<K, V, Ctx> {

    private final K key;
    private final AtomicReference<V> item = new AtomicReference<>();
    private volatile ItemStatus<K, V, Ctx> status;

    // ---- scheduler-lock-guarded state ----
    final Map<Long, ItemTicket<K, V, Ctx>> tickets = new HashMap<>();
    /** Highest ticket target, or {@link #status} when ticketless. Volatile so {@link #getTargetStatus()} snapshots are fresh. */
    volatile ItemStatus<K, V, Ctx> targetStatus;
    /** Highest ticket priority, or {@link Integer#MIN_VALUE} when ticketless. */
    int priority = Integer.MIN_VALUE;
    /** An advancement task for this holder is queued or running. */
    boolean advancing;
    /** Present in the scheduler's ready queue. */
    boolean queued;
    /** Set when a downgrade was requested while an advancement was running. */
    boolean downgradePending;
    /** Last advancement failure; cleared by the next ticket. */
    Throwable failure;
    // Under scheduler lock. One active next stage, so each bit is a single gate.
    ItemStatus<K, V, Ctx> slotStage;
    Object[] slotKeys;
    int missingSlots;

    /** Holders whose next-status dependencies include this holder. */
    final Set<ItemHolder<K, V, Ctx>> dependents = new HashSet<>();
    /** Dependency requirements declared for the current next status: dep key -> required status. */
    final Map<K, ItemStatus<K, V, Ctx>> depRequirements = new HashMap<>();

    ItemHolder(K key, ItemStatus<K, V, Ctx> initialStatus) {
        this.key = key;
        this.status = initialStatus;
        this.targetStatus = initialStatus;
    }

    public K getKey() {
        return this.key;
    }

    public AtomicReference<V> getItem() {
        return this.item;
    }

    public ItemStatus<K, V, Ctx> getStatus() {
        return this.status;
    }

    /** Highest status any live ticket demands (volatile snapshot; the field is scheduler-lock guarded). */
    public ItemStatus<K, V, Ctx> getTargetStatus() {
        return this.targetStatus;
    }

    /** Scheduler-lock only. */
    void setStatus(ItemStatus<K, V, Ctx> status) {
        this.status = status;
    }

    @Override
    public String toString() {
        return "ItemHolder[" + this.key + " @" + this.status + " ->" + this.targetStatus + "]";
    }
}
