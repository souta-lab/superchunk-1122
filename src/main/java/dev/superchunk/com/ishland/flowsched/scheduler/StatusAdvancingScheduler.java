package dev.superchunk.com.ishland.flowsched.scheduler;

import dev.superchunk.com.ishland.flowsched.executor.ExecutorManager;
import dev.superchunk.com.ishland.flowsched.structs.DynamicPriorityQueue;
import dev.superchunk.diag.SchedStats;
import dev.superchunk.com.ishland.flowsched.structs.SimpleObjectPool;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Advances holders through an {@link ItemStatus} lifecycle under ticket
 * demand (upstream {@code com.ishland.flowsched.scheduler.
 * StatusAdvancingScheduler}, rewritten for the 1.12.2 port).
 *
 * <p>Model: callers place {@link ItemTicket}s ("advance key K to at
 * least status S, with priority P"). The scheduler runs the
 * {@code upgradeToThis} step for the next status whenever every
 * dependency of that status is satisfied by the current state of the
 * dependency holders. Steps run on a fixed worker pool, except steps
 * whose status is {@link ItemStatus#requiresMainThread() main-thread
 * only}: those are executed by {@link #drainMainTasks(int)} (the owner
 * calls it from its main loop) or by any thread
 * {@linkplain #executeOneReadyTask(TaskFilter) helping} a ticket it
 * waits on. Tickets are one-shot: reaching the target completes and
 * releases them.
 *
 * <p><b>Deliberate deviation from upstream:</b> dependencies are pure
 * gates in this port. Upstream propagates demand through dependencies
 * (a ticket on a chunk creates tickets on its neighbours). In 1.12.2 the
 * chunk lifecycle has an external actor the scheduler does not own —
 * {@code PlayerChunkMap} unloads chunks on its own schedule — so
 * demand-propagating into a neighbour could resurrect a chunk the game
 * just unloaded. Advancement demand therefore only ever comes from
 * explicit tickets placed by the owner; a holder whose dependency is
 * absent or behind simply waits, exactly like a vanilla chunk waiting
 * for its neighbourhood to load.
 *
 * <p>Threading: all scheduler state is guarded by one lock; upgrade
 * steps execute outside the lock. Ticket futures are completed outside
 * the lock so callbacks can freely re-enter the scheduler.
 *
 * <p>Determinism: dirty-batch evaluation and equal-priority dispatch
 * follow the key order given at construction (unit A,
 * q-superchunk-port-0393 / 0567), so for a fixed demand history the
 * advancement sequence is reproducible; it does not depend on hash
 * iteration or on the order tickets happened to be placed in.
 *
 * <p>Diagnostics: when {@link SchedStats#ENABLED} is set, scheduler
 * events feed the {@code SchedStats} counters (q-0279). The mapping is:
 * ENQUEUE = holder offered to the ready queue; TICK = one dirty-batch
 * evaluation pass ({@code scheduleLocked}), split into TICK_BUSY /
 * TICK_IDLE by whether the pass enqueued anything; TICK_ADVANCE =
 * successful status advancement; TICK_DOWNGRADE = holder downgrade;
 * TICKET_ADD_DEP / TICKET_ADD_EXT = dependency requirement registered
 * on an existing / absent dependency holder; DEP_ADD / DEP_REMOVE =
 * dependency requirement added / dropped; TICKET_REMOVE = ticket
 * leaving a holder (satisfied, failed, released or downgrade-cleared);
 * TICKET_SAME_TARGET = ticket placed at or below the current status;
 * MARK_DIRTY = holder marked dirty; MARK_DIRTY_SCHEDULED = dirty
 * holder processed by a pass; CONTEXT = advancement execution started;
 * TICK_STALE = settled holder evicted by the owner's sweep;
 * TICK_CLEANUP = holder dropped from the scheduler map. Every call
 * site is guarded by {@code if (SchedStats.ENABLED)}, so the disabled
 * cost is one static-final read per event.
 */
public final class StatusAdvancingScheduler<K, V, Ctx> {

    public enum TaskFilter {
        /** Only steps that do not require the main thread. */
        WORKER,
        /** Only steps that require the main thread. */
        MAIN,
        /** Any step (used by a waiting thread helping its own ticket). */
        ANY
    }

    private final ItemStatus<K, V, Ctx>[] statuses;
    private final Ctx context;
    /**
     * Deterministic total order over keys (unit A of the 447 lineage,
     * q-superchunk-port-0393, re-landed on main by
     * q-superchunk-port-0567): dirty batches are evaluated in key order
     * and equal-priority ready-queue dispatch tie-breaks by key, so
     * advancement order no longer depends on hash iteration or
     * insertion history.
     */
    private final Comparator<? super K> keyOrder;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition workAvailable = this.lock.newCondition();
    private final Map<K, ItemHolder<K, V, Ctx>> holders = new java.util.LinkedHashMap<>();
    private final DynamicPriorityQueue<ItemHolder<K, V, Ctx>> ready;
    private final Set<ItemHolder<K, V, Ctx>> dirty = new HashSet<>();
    /** Holders waiting for a dependency key that has no holder yet: dep key -> waiters. */
    private static final boolean USE_SLOTS = Boolean.parseBoolean(
            System.getProperty("superchunk.scheduler.dependencySlots", "true"));
    // Indexed by position, surviving absence, eviction and replacement.
    private final Map<K, ItemHolder<K, V, Ctx>[]> slotOwners = new HashMap<>();
    private final Map<K, Set<ItemHolder<K, V, Ctx>>> waitingOnAbsent = new HashMap<>();
    private final AtomicLong ticketIds = new AtomicLong();
    /** Owns the worker threads; null when {@code workerCount == 0}. */
    private final ExecutorManager executorManager;
    /**
     * Pool for the per-call completion lists (the FlowSched
     * {@link SimpleObjectPool} struct's production consumer): every
     * public entry point checks one out, fills it under the lock, runs
     * it unlocked and returns it cleared. Lists never escape their
     * call, so pooling is exact.
     */
    private final SimpleObjectPool<ArrayList<Runnable>> completionLists =
            new SimpleObjectPool<>(pool -> new ArrayList<>(), list -> { }, ArrayList::clear, 16);
    private volatile boolean shutdown;

    /**
     * @param statuses  the status lifecycle (index 0 is the initial status)
     * @param context   passed to every status hook
     * @param workerCount background worker threads; 0 disables the pool
     *                  (all work then happens via helping / main drains)
     * @param threadNamePrefix worker thread name prefix
     */
    public StatusAdvancingScheduler(ItemStatus<K, V, Ctx>[] statuses, Ctx context, int workerCount, String threadNamePrefix) {
        this(statuses, context, workerCount, threadNamePrefix, null);
    }

    /**
     * @param keyOrder total order over keys used for deterministic batch
     *                 evaluation and equal-priority dispatch; null selects
     *                 the natural ordering of {@link Comparable} keys
     *                 (non-comparable keys compare equal and keep the
     *                 previous insertion-order behaviour)
     */
    public StatusAdvancingScheduler(ItemStatus<K, V, Ctx>[] statuses, Ctx context, int workerCount, String threadNamePrefix,
                                    Comparator<? super K> keyOrder) {
        if (statuses == null || statuses.length == 0) {
            throw new IllegalArgumentException("statuses must not be empty");
        }
        this.statuses = statuses;
        this.context = context;
        this.keyOrder = keyOrder != null ? keyOrder : naturalKeyOrder();
        this.ready = new DynamicPriorityQueue<>(Comparator.comparing(holder -> holder.getKey(), this.keyOrder));
        if (workerCount > 0) {
            // Worker capacity is owned by the FlowSched ExecutorManager
            // (upstream shape); the loops occupy their workers for the
            // scheduler's lifetime at top priority.
            this.executorManager = new ExecutorManager(workerCount, threadNamePrefix);
            for (int i = 0; i < workerCount; i++) {
                this.executorManager.execute(this::workerLoop, Integer.MAX_VALUE);
            }
        } else {
            this.executorManager = null;
        }
    }

    /** Natural ordering for {@link Comparable} keys; anything else compares equal. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static <T> Comparator<T> naturalKeyOrder() {
        return (a, b) -> {
            if (a == b) {
                return 0;
            }
            if (a == null) {
                return -1;
            }
            if (b == null) {
                return 1;
            }
            if (a instanceof Comparable comparable) {
                try {
                    return comparable.compareTo(b);
                } catch (ClassCastException ignored) {
                    return 0;
                }
            }
            return 0;
        };
    }

    /** The manager owning this scheduler's worker threads, or null when the pool is disabled. */
    public ExecutorManager executorManager() {
        return this.executorManager;
    }

    private ArrayList<Runnable> allocCompletions() {
        return this.completionLists.alloc();
    }

    private void releaseCompletions(ArrayList<Runnable> completions) {
        this.completionLists.release(completions);
    }

    // ------------------------------------------------------------------
    // tickets
    // ------------------------------------------------------------------

    /**
     * Places a one-shot ticket demanding {@code key} reach at least
     * {@code target}. When the holder already satisfies the target the
     * ticket completes immediately. A previous advancement failure on
     * the holder is cleared, i.e. a new ticket is also the retry signal.
     */
    public ItemTicket<K, V, Ctx> addTicket(K key, ItemStatus<K, V, Ctx> target, int priority) {
        ArrayList<Runnable> completions = allocCompletions();
        ItemTicket<K, V, Ctx> ticket;
        this.lock.lock();
        try {
            ItemHolder<K, V, Ctx> holder = getOrCreateHolderLocked(key);
            holder.failure = null;
            ticket = new ItemTicket<>(this.ticketIds.incrementAndGet(), holder, target, priority);
            holder.tickets.put(ticket.id(), ticket);
            if (SchedStats.ENABLED && target.ordinal() <= holder.getStatus().ordinal()) {
                SchedStats.count(SchedStats.TICKET_SAME_TARGET);
            }
            recomputeLocked(holder, completions);
            markDirtyLocked(holder);
            scheduleLocked(completions);
        } finally {
            this.lock.unlock();
        }
        runCompletions(completions);
        releaseCompletions(completions);
        return ticket;
    }

    /** Releases a ticket early; the holder stops advancing once its remaining demand is met. */
    public void releaseTicket(ItemTicket<K, V, Ctx> ticket) {
        ArrayList<Runnable> completions = allocCompletions();
        this.lock.lock();
        try {
            ItemHolder<K, V, Ctx> holder = ticket.holder();
            if (holder.tickets.remove(ticket.id()) != null) {
                if (SchedStats.ENABLED) {
                    SchedStats.count(SchedStats.TICKET_REMOVE);
                }
                recomputeLocked(holder, completions);
                markDirtyLocked(holder);
                scheduleLocked(completions);
            }
        } finally {
            this.lock.unlock();
        }
        runCompletions(completions);
        releaseCompletions(completions);
    }

    // ------------------------------------------------------------------
    // holder lifecycle driven by the owner
    // ------------------------------------------------------------------

    public ItemHolder<K, V, Ctx> getHolder(K key) {
        this.lock.lock();
        try {
            return this.holders.get(key);
        } finally {
            this.lock.unlock();
        }
    }

    /**
     * Registers an item that reached {@code status} outside the
     * scheduler (for the chunk system: a chunk vanilla code loaded
     * directly). Existing higher state is never lowered by adoption.
     */
    public ItemHolder<K, V, Ctx> adopt(K key, ItemStatus<K, V, Ctx> status, V item) {
        ArrayList<Runnable> completions = allocCompletions();
        ItemHolder<K, V, Ctx> holder;
        this.lock.lock();
        try {
            holder = getOrCreateHolderLocked(key);
            if (!holder.advancing && status.ordinal() > holder.getStatus().ordinal()) {
                holder.getItem().set(item);
                holder.setStatus(status);
                onStatusChangedLocked(holder, completions);
                scheduleLocked(completions);
            } else if (holder.getItem().get() == null) {
                holder.getItem().set(item);
            }
        } finally {
            this.lock.unlock();
        }
        runCompletions(completions);
        releaseCompletions(completions);
        return holder;
    }

    /**
     * Downgrades the holder for {@code key} back to the initial status,
     * running downgrade hooks and failing outstanding tickets. When an
     * advancement is currently running the downgrade is applied as soon
     * as it finishes. Ticketless holders at the initial status are
     * dropped from the scheduler entirely.
     */
    public void downgradeToInitial(K key) {
        ArrayList<Runnable> completions = allocCompletions();
        this.lock.lock();
        try {
            ItemHolder<K, V, Ctx> holder = this.holders.get(key);
            if (holder == null) {
                releaseCompletions(completions); // still empty at this point
                return;
            }
            if (holder.advancing) {
                holder.downgradePending = true;
                releaseCompletions(completions); // still empty at this point
                return;
            }
            downgradeLocked(holder, new StatusAbortException("holder downgraded by owner"), completions);
            scheduleLocked(completions);
        } finally {
            this.lock.unlock();
        }
        runCompletions(completions);
        releaseCompletions(completions);
    }

    // ------------------------------------------------------------------
    // task execution
    // ------------------------------------------------------------------

    /**
     * Executes one queued advancement step matching {@code filter} on
     * the calling thread. Returns false when nothing matched.
     */
    public boolean executeOneReadyTask(TaskFilter filter) {
        ItemHolder<K, V, Ctx> holder;
        ItemStatus<K, V, Ctx> toStatus;
        this.lock.lock();
        try {
            holder = pollReadyLocked(filter);
            if (holder == null) {
                return false;
            }
            toStatus = holder.getStatus().getNext();
        } finally {
            this.lock.unlock();
        }
        runUpgrade(holder, toStatus);
        return true;
    }

    /** Executes up to {@code maxTasks} queued main-thread steps; returns how many ran. */
    public int drainMainTasks(int maxTasks) {
        int ran = 0;
        while (ran < maxTasks && executeOneReadyTask(TaskFilter.MAIN)) {
            ran++;
        }
        return ran;
    }

    /**
     * Diagnostics snapshot of every busy holder (the set
     * {@link #busyHolderCount()} counts): one line per holder with its
     * key, current and target status, whether a step is in flight or
     * sitting in the ready queue, its outstanding ticket count, and the
     * dependency requirements that are currently unmet (with the
     * dependency's current status, or ABSENT when it has no holder).
     * The aggregate count alone cannot distinguish a holder merely
     * queued behind busy workers from one gated on a dependency that
     * nothing is advancing (q-superchunk-port-0549: a leg ended with
     * pending=10 and the count carried no way to tell which).
     */
    public List<String> busyHolderSnapshot() {
        this.lock.lock();
        try {
            List<String> lines = new ArrayList<>();
            for (ItemHolder<K, V, Ctx> holder : this.holders.values()) {
                if (!holder.advancing && !holder.queued
                        && holder.targetStatus.ordinal() <= holder.getStatus().ordinal()) {
                    continue;
                }
                StringBuilder sb = new StringBuilder();
                sb.append("key=").append(holder.getKey());
                sb.append(" status=").append(holder.getStatus());
                sb.append(" target=").append(holder.targetStatus);
                sb.append(" advancing=").append(holder.advancing);
                sb.append(" queued=").append(holder.queued);
                sb.append(" tickets=").append(holder.tickets.size());
                List<String> unmetDeps = new ArrayList<>();
                for (Map.Entry<K, ItemStatus<K, V, Ctx>> entry : holder.depRequirements.entrySet()) {
                    ItemHolder<K, V, Ctx> dep = this.holders.get(entry.getKey());
                    if (dep == null) {
                        unmetDeps.add(entry.getKey() + ":needs " + entry.getValue() + " has ABSENT");
                    } else if (dep.getStatus().ordinal() < entry.getValue().ordinal()) {
                        unmetDeps.add(entry.getKey() + ":needs " + entry.getValue() + " has " + dep.getStatus());
                    }
                }
                sb.append(" unmetDeps=[").append(String.join(", ", unmetDeps)).append(']');
                lines.add(sb.toString());
            }
            return lines;
        } finally {
            this.lock.unlock();
        }
    }

    /** Holders with unmet demand or a step in flight. */
    public int busyHolderCount() {
        this.lock.lock();
        try {
            int busy = 0;
            for (ItemHolder<K, V, Ctx> holder : this.holders.values()) {
                if (holder.advancing || holder.queued
                        || holder.targetStatus.ordinal() > holder.getStatus().ordinal()) {
                    busy++;
                }
            }
            return busy;
        } finally {
            this.lock.unlock();
        }
    }

    public int holderCount() {
        this.lock.lock();
        try {
            return this.holders.size();
        } finally {
            this.lock.unlock();
        }
    }

    /** Snapshot of the keys that currently have a holder, in insertion order. */
    public List<K> holderKeys() {
        this.lock.lock();
        try {
            return new ArrayList<>(this.holders.keySet());
        } finally {
            this.lock.unlock();
        }
    }

    /**
     * Downgrades settled holders (no tickets, no step in flight, demand
     * met) accepted by {@code filter}, keeping the first {@code keep} of
     * them in insertion order. The owner uses this to bound the cache of
     * materialised-but-unregistered items. Returns how many were evicted.
     */
    public int evictSettled(int keep, java.util.function.Predicate<ItemHolder<K, V, Ctx>> filter) {
        ArrayList<Runnable> completions = allocCompletions();
        int evicted = 0;
        this.lock.lock();
        try {
            int seen = 0;
            for (ItemHolder<K, V, Ctx> holder : new ArrayList<>(this.holders.values())) {
                if (holder.advancing || holder.queued || !holder.tickets.isEmpty()
                        || holder.targetStatus.ordinal() > holder.getStatus().ordinal()
                        || !filter.test(holder)) {
                    continue;
                }
                seen++;
                if (seen > keep) {
                    if (SchedStats.ENABLED) {
                        SchedStats.count(SchedStats.TICK_STALE);
                    }
                    downgradeLocked(holder, new StatusAbortException("settled holder evicted"), completions);
                    evicted++;
                }
            }
            if (evicted > 0) {
                scheduleLocked(completions);
            }
        } finally {
            this.lock.unlock();
        }
        runCompletions(completions);
        releaseCompletions(completions);
        return evicted;
    }

    public void shutdown() {
        this.shutdown = true;
        this.lock.lock();
        try {
            this.workAvailable.signalAll();
        } finally {
            this.lock.unlock();
        }
        if (this.executorManager != null) {
            this.executorManager.shutdown();
        }
    }

    // ------------------------------------------------------------------
    // internals (lock held unless noted)
    // ------------------------------------------------------------------

    private void workerLoop() {
        while (!this.shutdown) {
            ItemHolder<K, V, Ctx> holder;
            ItemStatus<K, V, Ctx> toStatus;
            this.lock.lock();
            try {
                holder = pollReadyLocked(TaskFilter.WORKER);
                if (holder == null) {
                    try {
                        this.workAvailable.awaitNanos(50_000_000L);
                    } catch (InterruptedException e) {
                        if (this.shutdown) {
                            return;
                        }
                    }
                    continue;
                }
                toStatus = holder.getStatus().getNext();
            } finally {
                this.lock.unlock();
            }
            runUpgrade(holder, toStatus);
        }
    }

    /** Runs outside the lock. */
    private void runUpgrade(ItemHolder<K, V, Ctx> holder, ItemStatus<K, V, Ctx> toStatus) {
        if (SchedStats.ENABLED) {
            SchedStats.count(SchedStats.CONTEXT);
        }
        CompletableFuture<Void> future;
        try {
            future = toStatus.upgradeToThis(this.context, holder);
            if (future == null) {
                future = CompletableFuture.completedFuture(null);
            }
        } catch (Throwable t) {
            future = new CompletableFuture<>();
            future.completeExceptionally(t);
        }
        future.whenComplete((ignored, error) -> onUpgradeComplete(holder, toStatus, error));
    }

    private void onUpgradeComplete(ItemHolder<K, V, Ctx> holder, ItemStatus<K, V, Ctx> toStatus, Throwable error) {
        ArrayList<Runnable> completions = allocCompletions();
        this.lock.lock();
        try {
            holder.advancing = false;
            if (error == null) {
                if (SchedStats.ENABLED) {
                    SchedStats.count(SchedStats.TICK_ADVANCE);
                }
                holder.setStatus(toStatus);
                onStatusChangedLocked(holder, completions);
            } else if (error instanceof StatusAbortException abort) {
                downgradeLocked(holder, abort, completions);
            } else {
                holder.failure = error;
                failTicketsAboveLocked(holder, holder.getStatus(), error, completions);
            }
            if (holder.downgradePending) {
                holder.downgradePending = false;
                if (this.holders.get(holder.getKey()) == holder) {
                    downgradeLocked(holder, new StatusAbortException("holder downgraded by owner"), completions);
                }
            }
            markDirtyLocked(holder);
            scheduleLocked(completions);
        } finally {
            this.lock.unlock();
        }
        runCompletions(completions);
        releaseCompletions(completions);
    }

    /** Status reached (by upgrade or adoption): satisfy tickets, wake dependents. Lock held. */
    private void onStatusChangedLocked(ItemHolder<K, V, Ctx> holder, List<Runnable> completions) {
        recomputeLocked(holder, completions);
        markDirtyLocked(holder);
        notifySlotsLocked(holder);
        for (ItemHolder<K, V, Ctx> dependent : holder.dependents) {
            markDirtyLocked(dependent);
        }
        Set<ItemHolder<K, V, Ctx>> waiters = this.waitingOnAbsent.remove(holder.getKey());
        if (waiters != null) {
            for (ItemHolder<K, V, Ctx> waiter : waiters) {
                markDirtyLocked(waiter);
            }
        }
    }

    /** Lock held. */
    private void downgradeLocked(ItemHolder<K, V, Ctx> holder, StatusAbortException cause, List<Runnable> completions) {
        if (SchedStats.ENABLED) {
            SchedStats.count(SchedStats.TICK_DOWNGRADE);
            for (int i = 0; i < holder.tickets.size(); i++) {
                SchedStats.count(SchedStats.TICKET_REMOVE);
            }
        }
        if (holder.queued) {
            this.ready.remove(holder);
            holder.queued = false;
        }
        // Fail every outstanding ticket: the item is gone.
        for (ItemTicket<K, V, Ctx> ticket : holder.tickets.values()) {
            completions.add(() -> ticket.completeExceptionally(cause));
        }
        holder.tickets.clear();
        holder.targetStatus = this.statuses[0];
        holder.priority = Integer.MIN_VALUE;
        holder.failure = null;
        ItemStatus<K, V, Ctx> status = holder.getStatus();
        while (status != this.statuses[0]) {
            try {
                status.downgradeFromThis(this.context, holder);
            } catch (Throwable ignored) {
                // Downgrade hooks must not throw; never let one break the sweep.
            }
            status = status.getPrev();
        }
        holder.getItem().set(null);
        holder.setStatus(this.statuses[0]);
        clearDependencyRegistrationLocked(holder);
        notifySlotsLocked(holder);
        for (ItemHolder<K, V, Ctx> dependent : holder.dependents) {
            markDirtyLocked(dependent);
        }
        Set<ItemHolder<K, V, Ctx>> waiters = this.waitingOnAbsent.remove(holder.getKey());
        if (waiters != null) {
            for (ItemHolder<K, V, Ctx> waiter : waiters) {
                markDirtyLocked(waiter);
            }
        }
        if (!holder.advancing) {
            if (this.holders.remove(holder.getKey(), holder) && SchedStats.ENABLED) {
                SchedStats.count(SchedStats.TICK_CLEANUP);
            }
        }
    }

    /** Recomputes target/priority from the ticket set and satisfies reached tickets. Lock held. */
    private void recomputeLocked(ItemHolder<K, V, Ctx> holder, List<Runnable> completions) {
        ItemStatus<K, V, Ctx> current = holder.getStatus();
        ItemStatus<K, V, Ctx> target = current;
        int priority = Integer.MIN_VALUE;
        List<ItemTicket<K, V, Ctx>> satisfied = null;
        for (ItemTicket<K, V, Ctx> ticket : holder.tickets.values()) {
            if (ticket.target().ordinal() <= current.ordinal()) {
                if (satisfied == null) {
                    satisfied = new ArrayList<>();
                }
                satisfied.add(ticket);
            } else {
                if (ticket.target().ordinal() > target.ordinal()) {
                    target = ticket.target();
                }
                if (ticket.priority() > priority) {
                    priority = ticket.priority();
                }
            }
        }
        if (satisfied != null) {
            for (ItemTicket<K, V, Ctx> ticket : satisfied) {
                holder.tickets.remove(ticket.id());
                if (SchedStats.ENABLED) {
                    SchedStats.count(SchedStats.TICKET_REMOVE);
                }
                completions.add(ticket::complete);
            }
        }
        holder.targetStatus = target;
        holder.priority = priority;
    }

    /** Lock held. */
    private void failTicketsAboveLocked(ItemHolder<K, V, Ctx> holder, ItemStatus<K, V, Ctx> reached,
                                         Throwable error, List<Runnable> completions) {
        List<ItemTicket<K, V, Ctx>> failed = new ArrayList<>();
        for (ItemTicket<K, V, Ctx> ticket : holder.tickets.values()) {
            if (ticket.target().ordinal() > reached.ordinal()) {
                failed.add(ticket);
            }
        }
        for (ItemTicket<K, V, Ctx> ticket : failed) {
            holder.tickets.remove(ticket.id());
            if (SchedStats.ENABLED) {
                SchedStats.count(SchedStats.TICKET_REMOVE);
            }
            completions.add(() -> ticket.completeExceptionally(error));
        }
        recomputeLocked(holder, completions);
    }

    /** Lock held. */
    private ItemHolder<K, V, Ctx> getOrCreateHolderLocked(K key) {
        ItemHolder<K, V, Ctx> holder = this.holders.get(key);
        if (holder == null) {
            holder = new ItemHolder<>(key, this.statuses[0]);
            this.holders.put(key, holder);
            Set<ItemHolder<K, V, Ctx>> waiters = this.waitingOnAbsent.remove(key);
            if (waiters != null) {
                for (ItemHolder<K, V, Ctx> waiter : waiters) {
                    markDirtyLocked(waiter);
                }
            }
        }
        return holder;
    }

    private void markDirtyLocked(ItemHolder<K, V, Ctx> holder) {
        if (SchedStats.ENABLED) {
            SchedStats.count(SchedStats.MARK_DIRTY);
        }
        this.dirty.add(holder);
    }

    /** Evaluates every dirty holder and enqueues the advanceable ones. Lock held. */
    private void scheduleLocked(List<Runnable> completions) {
        if (this.dirty.isEmpty()) {
            return;
        }
        List<ItemHolder<K, V, Ctx>> batch = new ArrayList<>(this.dirty);
        this.dirty.clear();
        // Deterministic total order (unit A, q-superchunk-port-0393 /
        // 0567): the dirty set is a HashSet, so without this sort the
        // evaluation order — and with it which advancement is offered
        // to the ready queue first — would follow hash iteration.
        // Sorting by key makes every pass reproducible.
        batch.sort(Comparator.comparing(holder -> holder.getKey(), this.keyOrder));
        boolean enqueued = false;
        for (ItemHolder<K, V, Ctx> holder : batch) {
            if (SchedStats.ENABLED) {
                SchedStats.count(SchedStats.MARK_DIRTY_SCHEDULED);
            }
            enqueued |= evaluateLocked(holder);
        }
        if (SchedStats.ENABLED) {
            SchedStats.count(SchedStats.TICK);
            SchedStats.count(enqueued ? SchedStats.TICK_BUSY : SchedStats.TICK_IDLE);
        }
        if (enqueued) {
            this.workAvailable.signalAll();
        }
    }

    /** Returns true when the holder sits in the ready queue after evaluation. Lock held. */
    private boolean evaluateLocked(ItemHolder<K, V, Ctx> holder) {
        if (this.holders.get(holder.getKey()) != holder) {
            return false; // dropped holder
        }
        if (holder.advancing) {
            return false;
        }
        if (holder.targetStatus.ordinal() <= holder.getStatus().ordinal()) {
            if (holder.queued) {
                this.ready.remove(holder);
                holder.queued = false;
            }
            clearDependencyRegistrationLocked(holder);
            maybeDropLocked(holder);
            return false;
        }
        ItemStatus<K, V, Ctx> next = holder.getStatus().getNext();
        if (next == null) {
            return false;
        }
        if (holder.slotStage != null && holder.slotStage != next) clearSlotsLocked(holder);
        boolean satisfied = USE_SLOTS && next.dependencySlotCount() > 0
                ? registerSlotsLocked(holder, next) : refreshDependenciesLocked(holder, next);
        if (!satisfied) {
            if (holder.queued) {
                this.ready.remove(holder);
                holder.queued = false;
            }
            return false;
        }
        if (holder.queued) {
            this.ready.updatePriority(holder, holder.priority);
        } else {
            this.ready.offer(holder, holder.priority);
            holder.queued = true;
            if (SchedStats.ENABLED) {
                SchedStats.count(SchedStats.ENQUEUE);
            }
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    private boolean registerSlotsLocked(ItemHolder<K, V, Ctx> owner, ItemStatus<K, V, Ctx> stage) {
        if (owner.slotStage == stage) return owner.missingSlots == 0;
        if (!owner.depRequirements.isEmpty()) clearDependencyRegistrationLocked(owner);
        int count = stage.dependencySlotCount();
        owner.slotStage = stage;
        owner.slotKeys = new Object[count];
        for (int i = 0; i < count; i++) {
            K key = stage.dependencyKey(owner.getKey(), i);
            owner.slotKeys[i] = key;
            slotOwners.computeIfAbsent(key, k -> new ItemHolder[count])[i] = owner;
            ItemHolder<K, V, Ctx> neighbour = holders.get(key);
            if (neighbour == null || neighbour.getStatus().ordinal() < stage.requiredOrdinal(i)) {
                owner.missingSlots |= 1 << i;
            }
            if (SchedStats.ENABLED) {
                SchedStats.count(SchedStats.DEP_ADD);
                SchedStats.count(neighbour == null ? SchedStats.TICKET_ADD_EXT : SchedStats.TICKET_ADD_DEP);
            }
        }
        return owner.missingSlots == 0;
    }

    private void notifySlotsLocked(ItemHolder<K, V, Ctx> neighbour) {
        if (slotOwners.isEmpty()) return;
        ItemHolder<K, V, Ctx>[] owners = slotOwners.get(neighbour.getKey());
        if (owners == null) return;
        for (int i = 0; i < owners.length; i++) {
            ItemHolder<K, V, Ctx> owner = owners[i];
            if (owner == null) continue;
            int before = owner.missingSlots;
            if (neighbour.getStatus().ordinal() >= owner.slotStage.requiredOrdinal(i)) {
                owner.missingSlots &= ~(1 << i);
            } else {
                owner.missingSlots |= 1 << i;
            }
            if ((before == 0) != (owner.missingSlots == 0)) markDirtyLocked(owner);
        }
    }

    private void clearSlotsLocked(ItemHolder<K, V, Ctx> owner) {
        for (int i = 0; i < owner.slotKeys.length; i++) {
            Object key = owner.slotKeys[i];
            ItemHolder<K, V, Ctx>[] owners = slotOwners.get(key);
            owners[i] = null;
            boolean empty = true;
            for (ItemHolder<K, V, Ctx> other : owners) empty &= other == null;
            if (empty) slotOwners.remove(key);
            if (SchedStats.ENABLED) SchedStats.count(SchedStats.DEP_REMOVE);
        }
        owner.slotKeys = null;
        owner.slotStage = null;
        owner.missingSlots = 0;
    }

    /**
     * Recomputes the dependency registration of {@code holder} for
     * advancing to {@code next} and reports whether every dependency is
     * currently satisfied. Lock held.
     */
    private boolean refreshDependenciesLocked(ItemHolder<K, V, Ctx> holder, ItemStatus<K, V, Ctx> next) {
        KeyStatusPair<K, V, Ctx>[] deps = next.getDependencies(holder);
        if ((deps == null || deps.length == 0) && holder.depRequirements.isEmpty()) return true;
        Map<K, ItemStatus<K, V, Ctx>> wanted = new HashMap<>();
        if (deps != null) {
            for (KeyStatusPair<K, V, Ctx> dep : deps) {
                if (dep != null && dep.key() != null && !dep.key().equals(holder.getKey())) {
                    wanted.put(dep.key(), dep.status());
                }
            }
        }
        // Unregister stale requirements.
        for (K oldKey : new ArrayList<>(holder.depRequirements.keySet())) {
            if (!wanted.containsKey(oldKey)) {
                ItemHolder<K, V, Ctx> oldDep = this.holders.get(oldKey);
                if (oldDep != null) {
                    oldDep.dependents.remove(holder);
                } else {
                    Set<ItemHolder<K, V, Ctx>> waiters = this.waitingOnAbsent.get(oldKey);
                    if (waiters != null) {
                        waiters.remove(holder);
                        if (waiters.isEmpty()) {
                            this.waitingOnAbsent.remove(oldKey);
                        }
                    }
                }
                holder.depRequirements.remove(oldKey);
                if (SchedStats.ENABLED) {
                    SchedStats.count(SchedStats.DEP_REMOVE);
                }
            }
        }
        boolean satisfied = true;
        for (Map.Entry<K, ItemStatus<K, V, Ctx>> entry : wanted.entrySet()) {
            K depKey = entry.getKey();
            ItemStatus<K, V, Ctx> required = entry.getValue();
            ItemHolder<K, V, Ctx> depHolder = this.holders.get(depKey);
            // Register on every evaluation, not only when the requirement
            // changes: a dependency holder can appear (creation), vanish
            // (downgrade/drop) and reappear between evaluations, and the
            // registration must track where it lives *now*, or the status
            // change that satisfies this holder never wakes it.
            boolean isNewRequirement = !holder.depRequirements.containsKey(depKey);
            if (depHolder != null) {
                depHolder.dependents.add(holder);
            } else {
                this.waitingOnAbsent.computeIfAbsent(depKey, k -> new HashSet<>()).add(holder);
            }
            holder.depRequirements.put(depKey, required);
            if (isNewRequirement && SchedStats.ENABLED) {
                SchedStats.count(SchedStats.DEP_ADD);
                SchedStats.count(depHolder != null ? SchedStats.TICKET_ADD_DEP : SchedStats.TICKET_ADD_EXT);
            }
            if (depHolder == null || depHolder.getStatus().ordinal() < required.ordinal()) {
                satisfied = false;
            }
        }
        return satisfied;
    }

    /** Read-only check of the holder's registered dependency requirements. Lock held. */
    private boolean dependenciesSatisfiedLocked(ItemHolder<K, V, Ctx> holder) {
        if (holder.slotStage != null) return holder.missingSlots == 0;
        for (Map.Entry<K, ItemStatus<K, V, Ctx>> entry : holder.depRequirements.entrySet()) {
            ItemHolder<K, V, Ctx> depHolder = this.holders.get(entry.getKey());
            if (depHolder == null || depHolder.getStatus().ordinal() < entry.getValue().ordinal()) {
                return false;
            }
        }
        return true;
    }

    /** Lock held. */
    private void clearDependencyRegistrationLocked(ItemHolder<K, V, Ctx> holder) {
        if (holder.slotStage != null) clearSlotsLocked(holder);
        if (SchedStats.ENABLED) {
            for (int i = 0; i < holder.depRequirements.size(); i++) {
                SchedStats.count(SchedStats.DEP_REMOVE);
            }
        }
        for (K depKey : holder.depRequirements.keySet()) {
            ItemHolder<K, V, Ctx> depHolder = this.holders.get(depKey);
            if (depHolder != null) {
                depHolder.dependents.remove(holder);
            } else {
                Set<ItemHolder<K, V, Ctx>> waiters = this.waitingOnAbsent.get(depKey);
                if (waiters != null) {
                    waiters.remove(holder);
                    if (waiters.isEmpty()) {
                        this.waitingOnAbsent.remove(depKey);
                    }
                }
            }
        }
        holder.depRequirements.clear();
    }

    /** Lock held. */
    private void maybeDropLocked(ItemHolder<K, V, Ctx> holder) {
        if (!holder.advancing && !holder.queued && holder.tickets.isEmpty()
                && holder.getStatus() == this.statuses[0]) {
            if (this.holders.remove(holder.getKey(), holder) && SchedStats.ENABLED) {
                SchedStats.count(SchedStats.TICK_CLEANUP);
            }
        }
    }

    /**
     * Picks the next dispatchable holder per {@code filter} and marks it
     * advancing. Lock held.
     */
    private ItemHolder<K, V, Ctx> pollReadyLocked(TaskFilter filter) {
        ItemHolder<K, V, Ctx> holder = this.ready.pollMatching(candidate -> {
            if (candidate.targetStatus.ordinal() <= candidate.getStatus().ordinal()) {
                return false;
            }
            ItemStatus<K, V, Ctx> next = candidate.getStatus().getNext();
            if (next == null) {
                return false;
            }
            if (!dependenciesSatisfiedLocked(candidate)) {
                return false; // a dependency dropped after enqueue; stays queued until it recovers
            }
            boolean main = next.requiresMainThread();
            return switch (filter) {
                case WORKER -> !main;
                case MAIN -> main;
                case ANY -> true;
            };
        });
        if (holder != null) {
            holder.queued = false;
            holder.advancing = true;
        }
        return holder;
    }

    private static void runCompletions(List<Runnable> completions) {
        for (Runnable completion : completions) {
            completion.run();
        }
    }
}
