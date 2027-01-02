package dev.superchunk.com.ishland.c2me.base.common.scheduler;

import dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkStage;
import dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem;
import dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.PopulateOrder;
import dev.superchunk.com.ishland.flowsched.scheduler.ItemHolder;
import dev.superchunk.com.ishland.flowsched.scheduler.ItemTicket;
import dev.superchunk.com.ishland.flowsched.scheduler.StatusAdvancingScheduler;
import net.minecraft.world.chunk.Chunk;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongConsumer;
import java.util.function.Predicate;

/**
 * The chunk system's scheduling policy owner (upstream
 * {@code com.ishland.c2me.base.common.scheduler.SchedulingManager},
 * adapted to the 1.12.2 lifecycle).
 *
 * <p>Upstream, {@code TheChunkSystem} does not talk to the FlowSched
 * scheduler directly: ticket placement, the priority policy and the
 * periodic reconcile live in a {@code SchedulingManager} that owns the
 * scheduler instance. The first port inlined all of that into
 * {@code ChunkSystem}; this class restores the separation:
 *
 * <ul>
 *   <li>It owns the {@link StatusAdvancingScheduler} (created over
 *       {@link ChunkStage#values()} with the owning system as
 *       context).</li>
 *   <li>It is the single definition of the priority policy:
 *       synchronous demand ({@value #PRIORITY_DEMAND}) outranks
 *       neighbour populate ({@value #PRIORITY_POPULATE}), which
 *       outranks speculative ring work. Ring priority is
 *       distance-scaled ({@link #ringPriority(int, int)}): within the
 *       ring, chunks nearer the centre are advanced first instead of
 *       all ring tickets sharing one flat priority.</li>
 *   <li>It runs the tick-end {@link #reconcile}: holders the owner
 *       reports as gone are downgraded to the initial status, and the
 *       settled BASE backlog (the materialised prefetch cache) is
 *       bounded by eviction.</li>
 * </ul>
 *
 * <p>What stays in {@code ChunkSystem}: the stage implementations
 * themselves (they are the scheduler's hooks), the loaded/registered
 * mirrors, and the decision of <em>which</em> holders are gone — the
 * manager is handed that as predicates so it never reaches into the
 * provider's state directly.
 */
public final class SchedulingManager {

    /** Synchronous provideChunk demand. */
    public static final int PRIORITY_DEMAND = 100;
    /** Neighbour populate around an already-loaded chunk. */
    public static final int PRIORITY_POPULATE = 50;
    /** Base priority of speculative ring tickets (before distance scaling). */
    public static final int PRIORITY_RING_BASE = 10;

    private final StatusAdvancingScheduler<Long, Chunk, ChunkSystem> scheduler;

    /**
     * Keys whose advancement is currently driven solely by dependency
     * demand ({@link #demandDependency}). The scheduler itself keeps
     * dependencies as pure gates (see StatusAdvancingScheduler's
     * deviation note); demand propagation lives here, in the owner, as
     * explicit tickets — the upstream shape. A key leaves this set when
     * a genuine synchronous demand ({@link #demand}) lands on it, and
     * {@link ChunkSystem} consumes the marker at registration time to
     * suppress the populate cascade for dependency-only chunks, which
     * is what bounds propagation to a single ring (a dependency chunk
     * never spawns populate tickets of its own, exactly like a vanilla
     * frontier chunk that was never provided).
     */
    private final Set<Long> dependencyOnly = ConcurrentHashMap.newKeySet();

    /**
     * Keys placed by {@link #demandPrewarm} (the spawn-grid prewarm
     * set, q-superchunk-port-0603): dependency demand must not mark
     * these dependency-only. Before this set existed, the spawn grid's
     * own provideChunk walk raced ahead of the prewarm and trapped
     * 121-174 of the 625 spawn chunks in the dependency-only /
     * cascade-suppressed state, where the populate order gate read
     * them as "not demanded" and let successors run first
     * (seat-2 audit qp-sc0602-0639 route 2). Entries are removed when
     * the holder is downgraded by {@link #reconcile}.
     */
    private final Set<Long> prewarmedKeys = ConcurrentHashMap.newKeySet();

    public SchedulingManager(ChunkSystem system, int workerThreads) {
        // The scheduler's deterministic key order is the populate start
        // order itself (PopulateOrder: z ascending, then x ascending),
        // so batch evaluation and equal-priority dispatch walk chunk
        // positions in the same sequence the populate start gate
        // enforces (q-superchunk-port-0567).
        this.scheduler = new StatusAdvancingScheduler<>(
                ChunkStage.values(), system, Math.max(1, workerThreads), "SuperChunk-ChunkSystem",
                PopulateOrder.KEY_ORDER);
    }

    /** The owned scheduler (diagnostics and stage-hook access). */
    public StatusAdvancingScheduler<Long, Chunk, ChunkSystem> scheduler() {
        return this.scheduler;
    }

    /**
     * Priority of a ring ticket at the given Chebyshev distance from
     * the ring centre: nearer chunks schedule first, and even the
     * farthest ring chunk stays below populate priority.
     */
    public static int ringPriority(int chebyshevDistance, int radius) {
        int within = Math.max(0, radius - Math.max(0, chebyshevDistance));
        return Math.min(PRIORITY_POPULATE - 1, PRIORITY_RING_BASE + within);
    }

    /** Places (or strengthens) a ticket at the demand priority. */
    public ItemTicket<Long, Chunk, ChunkSystem> demand(long key, ChunkStage target) {
        this.dependencyOnly.remove(key);
        return this.scheduler.addTicket(key, target, PRIORITY_DEMAND);
    }

    /**
     * Places a dependency ticket: demand propagated from a POPULATED
     * ticket whose gate needs this key at {@code target}. Marked
     * dependency-only (see {@link #dependencyOnly}) until a genuine
     * demand lands on the same key.
     */
    public void demandDependency(long key, ChunkStage target) {
        if (!this.prewarmedKeys.contains(key)) {
            this.dependencyOnly.add(key);
        }
        this.scheduler.addTicket(key, target, PRIORITY_POPULATE);
    }

    /** True while {@code key}'s advancement is driven solely by dependency demand. */
    public boolean isDependencyOnly(long key) {
        return this.dependencyOnly.contains(key);
    }

    /** True while {@code key} belongs to the prewarm (spawn grid) set. */
    public boolean isPrewarmed(long key) {
        return this.prewarmedKeys.contains(key);
    }

    /**
     * Consumes the dependency-only marker for {@code key}: true when
     * the key's advancement was driven solely by dependency demand.
     * Called by the owner at registration time.
     */
    public boolean consumeDependencyOnly(long key) {
        return this.dependencyOnly.remove(key);
    }

    /**
     * Marks {@code key} as part of the spawn-grid prewarm set and clears any
     * prior {@link #dependencyOnly} marker (q-superchunk-port-0709, Seat B).
     */
    public void markPrewarmed(long key) {
        this.prewarmedKeys.add(key);
        this.dependencyOnly.remove(key);
    }

    /** Places a high-priority BASE prewarm ticket (outranks populate so workers finish terrain first). */
    public void demandPrewarm(long key) {
        markPrewarmed(key);
        this.scheduler.addTicket(key, ChunkStage.BASE, PRIORITY_DEMAND - 1);
    }

    /**
     * Places a populate ticket at the flat populate priority
     * (q-superchunk-port-0603). The previous 4x4 graph coloring
     * (priority 50..65 by {@code ((x & 3) << 2) | (z & 3)}) inverted
     * the populate order on 75% of predecessor edges — a successor
     * outranked its own predecessors — and, combined with the old
     * spin-and-help start gate, was the largest seat-2 divergence
     * source (audit qp-sc0602-0639 route 1). With a flat priority the
     * scheduler's PopulateOrder.KEY_ORDER tie-break dispatches
     * populates in the fixed order itself, and the dispatch-time
     * gate in ChunkStage.POPULATED enforces it exactly.
     */
    public void demandPopulate(long key) {
        this.scheduler.addTicket(key, ChunkStage.POPULATED, PRIORITY_POPULATE);
    }

    /** Places a ring ticket at the distance-scaled ring priority. */
    public void demandRing(long key, int chebyshevDistance, int radius) {
        this.scheduler.addTicket(key, ChunkStage.BASE, ringPriority(chebyshevDistance, radius));
    }

    /** Adopts an externally materialised chunk at the given stage. */
    public ItemHolder<Long, Chunk, ChunkSystem> adopt(long key, ChunkStage stage, Chunk chunk) {
        return this.scheduler.adopt(key, stage, chunk);
    }

    public ItemHolder<Long, Chunk, ChunkSystem> holder(long key) {
        return this.scheduler.getHolder(key);
    }

    /** Drains queued main-thread steps; returns how many ran. */
    public int drainMain(int budget) {
        return this.scheduler.drainMainTasks(budget);
    }

    /**
     * True when any holder still has unmet {@link ChunkStage#ACCESSIBLE}
     * (or higher) demand and has not yet reached {@code ACCESSIBLE}
     * (q-superchunk-port-0709, shutdown registration drain).
     */
    public boolean hasPendingAccessible() {
        for (Long key : this.scheduler.holderKeys()) {
            ItemHolder<Long, Chunk, ChunkSystem> holder = this.scheduler.getHolder(key);
            if (holder != null
                    && holder.getStatus().ordinal() < ChunkStage.ACCESSIBLE.ordinal()
                    && holder.getTargetStatus().ordinal() >= ChunkStage.ACCESSIBLE.ordinal()) {
                return true;
            }
        }
        return false;
    }

    /** Executes one ready task matching {@code filter} on the calling thread. */
    public boolean executeOne(StatusAdvancingScheduler.TaskFilter filter) {
        return this.scheduler.executeOneReadyTask(filter);
    }

    /**
     * Tick-end reconcile: downgrades every holder at ACCESSIBLE or
     * beyond that {@code isGone} accepts (the owner also runs its own
     * bookkeeping cleanup via {@code onDowngrade}), then bounds the
     * settled BASE backlog to {@code baseCacheLimit} holders,
     * evicting only holders {@code evictable} accepts.
     */
    public void reconcile(Predicate<ItemHolder<Long, Chunk, ChunkSystem>> isGone,
                          LongConsumer onDowngrade,
                          int baseCacheLimit,
                          Predicate<ItemHolder<Long, Chunk, ChunkSystem>> evictable) {
        for (Long key : this.scheduler.holderKeys()) {
            ItemHolder<Long, Chunk, ChunkSystem> holder = this.scheduler.getHolder(key);
            if (holder == null) {
                continue;
            }
            if (holder.getStatus().ordinal() >= ChunkStage.ACCESSIBLE.ordinal() && isGone.test(holder)) {
                this.dependencyOnly.remove(key);
                this.prewarmedKeys.remove(key);
                onDowngrade.accept(key);
                this.scheduler.downgradeToInitial(key);
            }
        }
        this.scheduler.evictSettled(baseCacheLimit, evictable);
    }

    public int pendingCount() {
        return this.scheduler.busyHolderCount();
    }

    /** Diagnostics: per-busy-holder snapshot lines behind {@link #pendingCount()}. */
    public java.util.List<String> busyHolderSnapshot() {
        return this.scheduler.busyHolderSnapshot();
    }

    public int holderCount() {
        return this.scheduler.holderCount();
    }

    /** Wakes waiting worker threads (e.g. when a dispatch-time gate opens). */
    public void signalWorkAvailable() {
        this.scheduler.signalWorkAvailable();
    }

    public void shutdown() {
        this.scheduler.shutdown();
    }
}
