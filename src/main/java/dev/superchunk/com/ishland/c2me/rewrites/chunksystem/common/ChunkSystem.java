package dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common;

import dev.superchunk.SuperChunkDiag;
import dev.superchunk.SuperChunkMod;
import dev.superchunk.chunkio.AsyncAnvilIo;
import dev.superchunk.gpu.GpuConfig;
import dev.superchunk.gpu.GpuTerrainBatcher;
import dev.superchunk.gpu.OverworldGpuTerrain;
import dev.superchunk.gpu.VkComputeBackend;
import dev.superchunk.worldgen.ChunkRegionLock;
import dev.superchunk.worldgen.ParallelOverworldGenerator;
import dev.superchunk.com.ishland.c2me.base.common.scheduler.SchedulingManager;
import dev.superchunk.com.ishland.flowsched.scheduler.ItemHolder;
import dev.superchunk.com.ishland.flowsched.scheduler.ItemTicket;
import dev.superchunk.com.ishland.flowsched.scheduler.StatusAbortException;
import dev.superchunk.com.ishland.flowsched.scheduler.StatusAdvancingScheduler;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.minecraft.crash.CrashReport;
import net.minecraft.crash.CrashReportCategory;
import net.minecraft.util.ReportedException;
import net.minecraft.world.WorldServer;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;
import net.minecraft.world.chunk.storage.IChunkLoader;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import net.minecraft.world.gen.IChunkGenerator;
import net.minecraftforge.common.ForgeChunkManager;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The 1.12.2 chunk system: C2ME's status-scheduled chunk pipeline
 * ({@code TheChunkSystem}) translated onto {@code ChunkProviderServer}.
 *
 * <p>{@link ChunkProviderServerMixin} routes eligible
 * {@code provideChunk} calls here. A call demands its chunk at
 * {@link ChunkStage#ACCESSIBLE} through the FlowSched scheduler and
 * helps execute queued work while it waits, so the server thread is
 * never idle-blocked: disk loads and terrain generation for the
 * demanded chunk — and for the prefetch ring submitted around every
 * provided chunk — run ahead on the scheduler's workers, registration
 * ({@code loadedChunks} + {@code onLoad}) is drained on the server
 * thread, and decoration runs on workers once the 3&times;3
 * neighbourhood is accessible, instead of serialising inside the
 * demanding {@code provideChunk} call the way the vanilla cascade does.
 *
 * <p>Threading discipline (the compatibility contract):
 * <ul>
 *   <li>{@code loadedChunks} is only ever mutated on the server thread
 *       (the {@code ACCESSIBLE} stage, the dormant path and the inline
 *       fallback), exactly like vanilla. Workers consult the
 *       {@link #registeredChunks} mirror instead of the provider map.</li>
 *   <li>All terrain generation serialises on the same per-generator
 *       lock the prefetch wiring uses, because vanilla generators mutate
 *       shared state in {@code generateChunk}.</li>
 *   <li>Disk loads run on workers through
 *       {@code IChunkLoader.loadChunk} — the same call Forge's own
 *       {@code ChunkIOProvider} stage 1 performs off-thread. With
 *       {@code chunkio.async} on, the BASE stage's disk half moves to
 *       the {@link AsyncAnvilIo} executor instead, and the stage future
 *       completes only when the load (or the generation that follows
 *       it) is done.</li>
 *   <li>Unload reconciliation is a tick sweep: a holder whose chunk
 *       left {@code loadedChunks} is downgraded to
 *       {@link ChunkStage#EMPTY}, mirroring {@code PlayerChunkMap}'s
 *       ownership of the unload decision.</li>
 * </ul>
 */
public final class ChunkSystem {

    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-ChunkSystem");

    /** Demand placed by {@code provideChunk} itself. The priority policy
     *  itself is owned by {@code SchedulingManager}; these stay as aliases. */
    public static final int PRIORITY_DEMAND = SchedulingManager.PRIORITY_DEMAND;
    /** Decoration demand submitted around provided chunks. */
    public static final int PRIORITY_POPULATE = SchedulingManager.PRIORITY_POPULATE;
    /** Prefetch-ring base priority; ring tickets are distance-scaled by
     *  {@code SchedulingManager.ringPriority}. */
    public static final int PRIORITY_RING = SchedulingManager.PRIORITY_RING_BASE;

    /** Main-thread registrations drained per provider tick. */
    private static final int MAIN_DRAIN_BUDGET = 32;
    /** Maximum time (ms) spent draining pending ACCESSIBLE registrations before shutdown save. */
    static final long SHUTDOWN_ACCESSIBLE_DRAIN_BUDGET_MS = 10_000L;
    /** Settled BASE (materialised, unregistered) chunks kept as a prefetch cache. */
    private static final int BASE_CACHE_LIMIT = 1024;
    /** Watchdog for the provideChunk helping loop; on expiry the vanilla inline path runs. */
    private static final long DEMAND_WATCHDOG_NANOS = 120_000_000_000L;

    // One-time stage-thread evidence (§2-7): the log line names the thread
    // the BASE / POPULATED stage first executed on.
    private static final java.util.concurrent.atomic.AtomicBoolean STAT_MATERIALIZE_THREAD_LOGGED =
            new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicBoolean STAT_POPULATE_THREAD_LOGGED =
            new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicBoolean STAT_MATERIALIZE_WORKER_LOGGED =
            new java.util.concurrent.atomic.AtomicBoolean();
    // Populate candidate 1 (q-superchunk-port-0317): while a thread is in the
    // tryLock+help loop for the populate region lock, nested populate stages
    // it helps must not re-enter that loop (unbounded recursion); they fall
    // back to the blocking lockRegion instead.
    private static final ThreadLocal<Boolean> POPULATE_LOCK_HELPING = new ThreadLocal<>();
    public static final AtomicLong STAT_POPULATE_LOCK_HELPED = new AtomicLong();
    // q-superchunk-port-0525: while a thread is executing the populate body
    // (timedPopulate) it already holds its own region stripes and may also
    // hold vanilla StructureStart monitors (generateStructure synchronizes
    // on the start). A nested populate reached from there via
    // provideChunk -> helpOneTask must never block on another region:
    // the holder of that region can be waiting for the very structure
    // monitor this thread holds, which is the AB-BA deadlock captured in
    // qp-sc0524-0459 (jstack-0519.txt). Nested populates therefore take
    // the region with tryLock only and abort (holder downgrade) when it
    // is busy. The abort alone leaves no re-trigger in the steady state
    // (audit q-superchunk-port-0529), so the defer site also records the
    // key in populateDeferred and the tick-end scan re-demands it
    // (q-superchunk-port-0531).
    private static final ThreadLocal<Boolean> POPULATE_EXECUTING = new ThreadLocal<>();
    public static final AtomicLong STAT_POPULATE_NESTED_DEFERRALS = new AtomicLong();
    // Populate start order (q-superchunk-port-0567, reworked by
    // q-superchunk-port-0603): the order is no longer a spin-and-help
    // gate inside runPopulate. The 0567 shape let every helped
    // populate bypass the gate entirely (POPULATE_ORDER_HELPING), and
    // the seat-2 audit (qp-sc0602-0639) proved from the primary logs
    // that in practice almost every populate ran through that bypass.
    // The order now lives at dispatch time: ChunkStage.POPULATED's
    // isDispatchReady consults {@link #isPopulateOrderReady(long)}
    // under the scheduler lock, so a populate is only ever dispatched
    // once every blocking predecessor has *completed* POPULATED —
    // a strictly stronger guarantee than the old "has begun" gate,
    // and one no helping path can skip.
    /**
     * Liveness bound for the dispatch gate: a chunk whose blocking
     * predecessor has not completed within this window is treated as
     * stuck (its predecessor's stage chain is wedged in a way the
     * gate cannot fix) and the populate is dispatched unordered,
     * counted in {@link #STAT_POPULATE_ORDER_GATE_TIMEOUTS} so a
     * verification leg can see the run was not clean. Determinism
     * yields to liveness only past this bound, never silently.
     */
    private static final long POPULATE_ORDER_GATE_WATCHDOG_NANOS = 60_000_000_000L;
    /** Populate dispatches deferred by the order gate at least once (one count per chunk). */
    public static final AtomicLong STAT_POPULATE_ORDER_GATE_WAITS = new AtomicLong();
    /** Total wall time populates spent deferred at the dispatch gate. */
    public static final AtomicLong STAT_POPULATE_ORDER_GATE_WAIT_NS = new AtomicLong();
    /** Dispatch-gate deferrals abandoned by the watchdog (the run was not order-clean). */
    public static final AtomicLong STAT_POPULATE_ORDER_GATE_TIMEOUTS = new AtomicLong();
    /** First-deferral nanoTime per key at the dispatch gate (watchdog + wait accounting). */
    private final ConcurrentHashMap<Long, Long> populateOrderBlockSince = new ConcurrentHashMap<>();
    /** Keys already counted in {@link #STAT_POPULATE_ORDER_GATE_WAITS} for their current block episode. */
    private final Set<Long> populateOrderBlockCounted = ConcurrentHashMap.newKeySet();

    // Run statistics, surfaced through /sc chunksystem.
    public static final AtomicLong STAT_DEMANDED = new AtomicLong();
    public static final AtomicLong STAT_FROM_DISK = new AtomicLong();
    public static final AtomicLong STAT_GENERATED = new AtomicLong();
    public static final AtomicLong STAT_REGISTERED = new AtomicLong();
    public static final AtomicLong STAT_POPULATE_RUNS = new AtomicLong();
    public static final AtomicLong STAT_FALLBACKS = new AtomicLong();
    public static final AtomicLong STAT_ABORTS = new AtomicLong();
    // Dependency demand (q-superchunk-port-0328): POPULATED tickets whose
    // vanilla-exact gate (east / south / south-east at ACCESSIBLE) reaches
    // outside the demanded area place explicit dependency tickets for
    // those neighbours, restoring the demand propagation upstream has
    // and this port originally dropped (dependencies were pure gates, so
    // the outer ring of any bounded demand area waited forever — the
    // 25x25 spawn grid stalled at 529/625 populated, ~46% of full_ms).
    public static final AtomicLong STAT_DEP_DEMANDED = new AtomicLong();
    /** Registrations that arrived via dependency demand only; their populate cascade is suppressed (propagation stays one ring deep). */
    public static final AtomicLong STAT_DEP_SUPPRESSED = new AtomicLong();

    // Populate-phase instrumentation (q-superchunk-port-0329): where does
    // the wall time between "all 625 registered" and "pending=0" go?
    // Decomposed per POPULATED stage execution into ticket wait (ticket
    // placement -> stage start: gate wait + ready-queue latency), region
    // lock wait (tryLock/help loop), and the chunk.populate call itself.
    // Phase span markers use raw nanoTime; only differences are surfaced.
    public static final AtomicLong STAT_POP_TICKET_WAIT_NS = new AtomicLong();
    public static final AtomicLong STAT_POP_TICKET_WAIT_MAX_NS = new AtomicLong();
    public static final AtomicLong STAT_POP_LOCK_WAIT_NS = new AtomicLong();
    public static final AtomicLong STAT_POP_EXEC_NS = new AtomicLong();
    public static final AtomicLong STAT_POP_EXEC_MAX_NS = new AtomicLong();
    /** POPULATED stage executions that ran on the owner (server) thread instead of a scheduler worker. */
    public static final AtomicLong STAT_POP_EXEC_OWNER = new AtomicLong();
    public static final AtomicLong STAT_POP_FIRST_TICKET_NS = new AtomicLong();
    public static final AtomicLong STAT_POP_FIRST_START_NS = new AtomicLong();
    public static final AtomicLong STAT_POP_LAST_END_NS = new AtomicLong();
    private static final java.util.concurrent.atomic.AtomicInteger POP_EXEC_INFLIGHT =
            new java.util.concurrent.atomic.AtomicInteger();
    public static final java.util.concurrent.atomic.AtomicInteger STAT_POP_EXEC_CONC_MAX =
            new java.util.concurrent.atomic.AtomicInteger();
    /** nanoTime of the first outstanding populate ticket per key (consumed at stage start). */
    private final ConcurrentHashMap<Long, Long> populateTicketNanos = new ConcurrentHashMap<>();
    /** Suppressed cascades later fired by a genuine provideChunk demand for the same position. */
    public static final AtomicLong STAT_DEP_PROMOTED = new AtomicLong();
    /** Deferred populates re-demanded by the tick-end scan (q-superchunk-port-0531). */
    public static final AtomicLong STAT_POPULATE_DEFER_RECOVERED = new AtomicLong();


    private final ChunkProviderServer provider;
    private final WorldServer world;
    private final IChunkGenerator generator;
    private final IChunkLoader chunkLoader;
    private final Long2ObjectMap<Chunk> loadedChunks;
    private static final java.util.Map<ChunkProviderServer, ChunkSystem> BY_PROVIDER =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    /**
     * Worlds currently inside {@code WorldServer.createSpawnPosition} and
     * awaiting {@link #prewarmSpawnGrid} (q-superchunk-port-0711): while a
     * world is in this set, {@link #isPopulateOrderReady} holds back
     * {@code POPULATED} dispatch so chunks probed during spawn-point search
     * (e.g. {@code (16..19, 9..10)}) cannot populate out of
     * {@link PopulateOrder} before {@code prewarmSpawnGrid} registers all
     * 625 spawn-grid keys in {@code prewarmedKeys}. Weak keys prevent leaks.
     */
    private static final java.util.Set<WorldServer> WORLDS_AWAITING_SPAWN_PREWARM =
            java.util.Collections.synchronizedSet(
                    java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>()));

    private final ReentrantLock genLock;
    private final ParallelOverworldGenerator parallelOverworld;
    private final ChunkRegionLock populateRegionLock = new ChunkRegionLock();

    /**
     * Serialises GPU batch prefetch sessions (q-superchunk-port-0306). Before
     * 0306, prefetch only ever ran under {@link #genLock}; with parallel
     * generation enabled under {@code gpu.enabled=true} it is called from
     * worker threads instead, and this lock preserves the one-session-at-a
     * -time shape {@code OverworldGpuTerrain.batchPrefetchTerrain} was built
     * for. Lock order: genLock → gpuPrefetchLock → GPU BATCH_LOCK, never the
     * reverse.
     */
    private final Object gpuPrefetchLock = new Object();
    private final int ringRadius;
    /** The server thread (captured at construction, which happens inside a server-thread provideChunk). */
    private final Thread ownerThread;
    /** Ticket placement, priority policy and reconcile: owned by the SchedulingManager. */
    private final SchedulingManager scheduling;
    /** Mirror of the provider's loaded set, safe to read from workers. */
    private final ConcurrentHashMap<Long, Chunk> registeredChunks = new ConcurrentHashMap<>();
    /**
     * Registered chunks whose populate cascade was suppressed because
     * they arrived via dependency demand only (q-superchunk-port-0328),
     * and which have not since received a POPULATED ticket. Bounded by
     * construction: entries are added only at dependency-only
     * registration (one gate ring per genuine demand area) and removed
     * when a populate ticket lands, when the holder is downgraded, or
     * when {@link #promoteSuppressedNearPlayers} promotes them on
     * genuine demand (q-superchunk-port-0331).
     */
    private final Set<Long> cascadeSuppressed = ConcurrentHashMap.newKeySet();
    /**
     * Chunks whose POPULATED stage deferred (q-superchunk-port-0525's
     * nested-populate tryLock abort) and whose holder was therefore
     * downgraded away, leaving no ticket, no holder and no re-trigger
     * in the steady state (audit q-superchunk-port-0529: the "next
     * populate trigger" the defer comment relied on only exists while
     * neighbours are still registering). The tick-end scan
     * ({@link #redemandDeferredPopulates}) re-places their demand.
     *
     * <p>Unlike {@link #cascadeSuppressed} this set needs no
     * player-presence gate: an entry exists only for a chunk whose
     * populate was already genuinely demanded and actually started
     * executing, so re-demanding it creates no new demand and cannot
     * widen the frontier — it completes demand that was already
     * placed. Entries are dropped when the chunk unloads, when a
     * populate ticket is outstanding again, or when the re-demand
     * lands.
     */
    private final Set<Long> populateDeferred = ConcurrentHashMap.newKeySet();
    /**
     * Positions whose populate body has begun (the start gate's
     * marker, q-superchunk-port-0567). Entries are added by
     * {@link #runPopulate} immediately before the populate body runs
     * and removed only when the holder is downgraded (the
     * {@link #onTickEnd} cleanup), so a waiter can distinguish
     * "predecessor demanded but not yet begun" from "predecessor
     * already went" without a completion race: once a predecessor has
     * populated, its holder no longer carries outstanding POPULATED
     * demand, so the gate condition is false regardless of the marker.
     */
    private final Set<Long> populateBegan = ConcurrentHashMap.newKeySet();
    /**
     * Positions whose BASE stage came from disk, with the data the
     * ACCESSIBLE stage still owes them: for Anvil loads the root NBT
     * compound (its "Level" tag feeds the deferred loadEntities on the
     * server thread — see materialize), for other loaders the
     * {@link #NO_ENTITY_DATA} sentinel. Consumed by register().
     */
    private final ConcurrentHashMap<Long, NBTTagCompound> fromDisk = new ConcurrentHashMap<>();
    /** Marker for disk loads that carry no deferred entity data. */
    private static final NBTTagCompound NO_ENTITY_DATA = new NBTTagCompound();
    /** Last generated chunk coordinates (guarded by genLock) for GPU batch stride prediction. */
    private boolean hasLastGen;
    private int lastGenX;
    private int lastGenZ;

    public ChunkSystem(ChunkProviderServer provider, WorldServer world, IChunkGenerator generator,
                       IChunkLoader chunkLoader, Long2ObjectMap<Chunk> loadedChunks,
                       ReentrantLock genLock, int workerThreads, int ringRadius) {
        this.provider = provider;
        this.world = world;
        this.generator = generator;
        this.chunkLoader = chunkLoader;
        this.loadedChunks = loadedChunks;
        this.genLock = genLock;
        this.parallelOverworld = ParallelOverworldGenerator.tryCreate(generator);
        this.ringRadius = Math.max(0, ringRadius);
        this.ownerThread = Thread.currentThread();
        this.scheduling = new SchedulingManager(this, workerThreads);
        BY_PROVIDER.put(provider, this);
    }

    /**
     * POPULATED adopt for a deferred activation drained by
     * {@code PendingChunkActivations} (K2 fix Layer 1, Site A): the
     * drain runs on the server thread after populate actually ran, so
     * this is the deferred counterpart of the inline dormant branch's
     * post-populate adopt.
     */
    public void adoptPopulatedFromActivation(long key, Chunk chunk) {
        this.scheduling.adopt(key, ChunkStage.POPULATED, chunk);
    }

    /** Looks up (creating via one spawn-center provideChunk if needed) the ChunkSystem for {@code provider}. */
    public static ChunkSystem getOrCreateForSpawn(ChunkProviderServer provider) {
        return BY_PROVIDER.get(provider);
    }

    /**
     * Marks {@code world} as undergoing {@code createSpawnPosition} so
     * {@code POPULATED} dispatch waits until {@link #prewarmSpawnGrid} has
     * populated {@code prewarmedKeys} (q-superchunk-port-0711).
     */
    public static void beginSpawnPositionInit(WorldServer world) {
        if (world != null) {
            WORLDS_AWAITING_SPAWN_PREWARM.add(world);
        }
    }

    /**
     * Clears the pre-prewarm {@code POPULATED} dispatch hold for {@code world}
     * and wakes waiting scheduler workers (q-superchunk-port-0711).
     */
    public static void endSpawnPositionInit(WorldServer world) {
        if (world == null) {
            return;
        }
        if (WORLDS_AWAITING_SPAWN_PREWARM.remove(world)) {
            ChunkProviderServer provider = world.getChunkProvider();
            ChunkSystem system = provider != null ? BY_PROVIDER.get(provider) : null;
            if (system != null) {
                system.scheduling.signalWorkAvailable();
            }
        }
    }

    /** True while this world is still between {@code createSpawnPosition} and {@code prewarmSpawnGrid}. */
    boolean isAwaitingSpawnPrewarm() {
        return this.world != null && WORLDS_AWAITING_SPAWN_PREWARM.contains(this.world);
    }

    /**
     * Pre-submits the 25x25 vanilla spawn grid into the scheduler at high
     * BASE priority so all CPU workers generate the spawn region in parallel.
     *
     * <p>Fix (q-superchunk-port-0709, Seat B): {@code WorldServer.createSpawnPosition()}
     * runs before {@code initialWorldChunkLoad()} invokes this method and may
     * already have loaded spawn-area chunks — and their east/south/SE
     * populate dependencies inside the 25x25 grid — before {@code prewarmedKeys}
     * was populated, trapping those internal chunks in {@code dependencyOnly} /
     * {@code cascadeSuppressed}. Pass 1 marks every key in the 25x25 grid as
     * prewarmed (clearing {@code dependencyOnly} and {@code cascadeSuppressed})
     * before Pass 2 places any tickets; Pass 2 ensures already-registered/loaded
     * grid chunks also receive populate demand (or POPULATED adoption if already
     * terrain-populated), while not-yet-loaded grid chunks receive the BASE
     * prewarm ticket.
     */
    public void prewarmSpawnGrid(int spawnX, int spawnZ) {
        for (int k = -192; k <= 192; k += 16) {
            for (int l = -192; l <= 192; l += 16) {
                int cx = (spawnX + k) >> 4;
                int cz = (spawnZ + l) >> 4;
                long key = ChunkPos.asLong(cx, cz);
                this.scheduling.markPrewarmed(key);
                if (this.cascadeSuppressed.remove(key)) {
                    STAT_DEP_PROMOTED.incrementAndGet();
                }
            }
        }
        for (int k = -192; k <= 192; k += 16) {
            for (int l = -192; l <= 192; l += 16) {
                int cx = (spawnX + k) >> 4;
                int cz = (spawnZ + l) >> 4;
                long key = ChunkPos.asLong(cx, cz);
                Chunk existing = this.loadedChunks.get(key);
                if (existing == null) {
                    existing = this.registeredChunks.get(key);
                }
                if (existing != null) {
                    this.registeredChunks.putIfAbsent(key, existing);
                    if (existing.isTerrainPopulated()) {
                        ItemHolder<Long, Chunk, ChunkSystem> holder = this.scheduling.holder(key);
                        if (holder == null || holder.getStatus().ordinal() < ChunkStage.POPULATED.ordinal()) {
                            this.scheduling.adopt(key, ChunkStage.POPULATED, existing);
                        }
                    } else {
                        submitPopulateSingle(cx, cz);
                    }
                    continue;
                }
                this.scheduling.demandPrewarm(key);
            }
        }
        endSpawnPositionInit(this.world);
    }

    // ------------------------------------------------------------------
    // provideChunk entry (server thread)
    // ------------------------------------------------------------------

    public Chunk provideChunk(int x, int z) {
        long key = ChunkPos.asLong(x, z);
        Chunk loaded = this.provider.getLoadedChunk(x, z);
        if (loaded != null) {
            // Vanilla parity: a loaded chunk is returned as-is. The
            // populate cascade trigger lives in register() (the moment a
            // neighbourhood can complete), NOT here — decoration code
            // calls back into provideChunk per block step, and any
            // scheduler work on this path amplifies combinatorially.
            // (q-superchunk-port-0328: an earlier shape of this fix put
            // an owed-cascade release here for dependency-only chunks;
            // the bench showed world ticking touches frontier chunks
            // through this path every tick, making the frontier
            // self-propagating — registered passed 47,000 against a
            // genuine demand of 625. Dependency-only registrations now
            // simply never cascade; see registerChunkNow.)
            return loaded;
        }
        if (this.inlineLoads.get().contains(key)) {
            LOGGER.warn("Re-entrant provideChunk for ({}, {}) during its own inline load; "
                    + "serving an empty chunk to the nested caller", x, z);
            // A fresh Chunk reads as all-air, like the vanilla empty
            // chunk — whose class is not loadable by name in the SRG
            // runtime (ClassNotFoundException observed live), so it
            // cannot be referenced here.
            return new Chunk(this.world, x, z);
        }
        // Dormant chunks keep the exact vanilla loadChunk treatment:
        // register, onLoad, cascade — inline, on this thread when this
        // IS the owner (server) thread. Off-thread, Chunk.onLoad would
        // run WorldServer.loadEntities (and its duplicate-UUID
        // removeEntityDangerously branch) concurrently with the server
        // thread — the K2 race — so the activation is deferred instead:
        // the chunk is published and adopted ACCESSIBLE now, and
        // onLoad + populate run on the server thread at the next tick
        // head via PendingChunkActivations (K2 fix Layer 1, Site A;
        // q-superchunk-port-0512, design qp-sc0510-1032 section 3.1).
        // Gated by the same worldgen.deferEntityLoads flag as Layer 2.
        Chunk dormant = ForgeChunkManager.fetchDormantChunk(key, this.world);
        if (dormant != null) {
            this.loadedChunks.put(key, dormant);
            this.registeredChunks.put(key, dormant);
            if (Thread.currentThread() != this.ownerThread
                    && SuperChunkMod.config().deferEntityLoads()) {
                this.scheduling.adopt(key, ChunkStage.ACCESSIBLE, dormant);
                dev.superchunk.server.PendingChunkActivations.forWorld(this.world)
                        .offer(dormant, true, this.provider, this.generator, this);
                submitRing(x, z);
                return dormant;
            }
            SuperChunkDiag.recordK2OnLoad(SuperChunkDiag.ONLOAD_DORMANT,
                    Thread.currentThread() == this.ownerThread);
            dormant.onLoad();
            this.scheduling.adopt(key, ChunkStage.ACCESSIBLE, dormant);
            dormant.populate(this.provider, this.generator);
            if (dormant.isTerrainPopulated()) {
                this.scheduling.adopt(key, ChunkStage.POPULATED, dormant);
            }
            submitRing(x, z);
            return dormant;
        }

        // Re-entrant demand while this thread already holds genLock (e.g. a
        // populate worker's cascading worldgen load): no other thread can
        // acquire genLock to run BASE/generateChunk, so waiting on an async
        // BASE stage would deadlock. Materialize BASE inline on this thread
        // first, then demand ACCESSIBLE (which only needs main-thread register
        // and never touches genLock).
        if (this.genLock.isHeldByCurrentThread() || this.populateRegionLock.isHeldByCurrentThread()) {
            ItemHolder<Long, Chunk, ChunkSystem> existingHolder = this.scheduling.holder(key);
            if (existingHolder == null || existingHolder.getStatus().ordinal() < ChunkStage.BASE.ordinal()) {
                Chunk materialized = loadFromDiskOrNull(x, z);
                if (materialized == null) {
                    try {
                        if (this.parallelOverworld != null) {
                            synchronized (this.gpuPrefetchLock) {
                                tryBatchPrefetchGpu(x, z);
                            }
                            materialized = this.parallelOverworld.generateChunk(x, z);
                        } else {
                            tryBatchPrefetchGpu(x, z);
                            materialized = this.generator.generateChunk(x, z);
                        }
                    } catch (Throwable t) {
                        throw generationCrash(t, x, z);
                    }
                    if (materialized == null) {
                        throw new IllegalStateException("Chunk generator returned null for (" + x + ", " + z + ")");
                    }
                    STAT_GENERATED.incrementAndGet();
                } else {
                    STAT_FROM_DISK.incrementAndGet();
                }
                this.scheduling.adopt(key, ChunkStage.BASE, materialized);
            }
        }

        ItemTicket<Long, Chunk, ChunkSystem> ticket =
                this.scheduling.demand(key, ChunkStage.ACCESSIBLE);
        STAT_DEMANDED.incrementAndGet();
        long deadline = System.nanoTime() + DEMAND_WATCHDOG_NANOS;
        while (!ticket.future().isDone()) {
            if (!helpOneTask()) {
                LockSupport.parkNanos(25_000L);
            }
            if (System.nanoTime() - deadline > 0) {
                LOGGER.error("Chunk system demand for ({}, {}) exceeded the watchdog; "
                        + "falling back to the vanilla inline path", x, z);
                STAT_FALLBACKS.incrementAndGet();
                return inlineFallback(x, z);
            }
        }
        if (ticket.future().isCompletedExceptionally()) {
            Throwable cause;
            try {
                ticket.future().join();
                cause = null;
            } catch (CompletionException e) {
                cause = e.getCause() != null ? e.getCause() : e;
            }
            if (cause instanceof ReportedException reported) {
                throw reported;
            }
            if (cause instanceof StatusAbortException) {
                // The chunk raced an unload/downgrade while being
                // demanded; serve it through the vanilla inline path.
                STAT_ABORTS.incrementAndGet();
                return inlineFallback(x, z);
            }
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new CompletionException(cause);
        }
        Chunk chunk = this.provider.getLoadedChunk(x, z);
        if (chunk == null) {
            STAT_FALLBACKS.incrementAndGet();
            // q-superchunk-port-0513 (K2 fix step 2, Site B unification):
            // route through inlineFallback so this last unguarded caller
            // inherits its owner-thread check; an off-thread caller gets
            // the StatusAbortException self-healing path instead of an
            // off-thread loadChunk + Chunk.onLoad (design qp-sc0510-1032
            // section 3.2).
            chunk = inlineFallback(x, z);
        }
        // No submitPopulateAround here: register() fired it when this
        // chunk (and each neighbour) became ACCESSIBLE.
        submitRing(x, z);
        return chunk;
    }

    /**
     * Executes one queued scheduler task as help for a waiting demand.
     *
     * <p>Thread discipline: main-thread (ACCESSIBLE) tasks may only run
     * on the owner (server) thread, so worker threads helping a nested
     * demand only take worker tasks. The owner thread prefers main
     * tasks and takes a worker task only when the generation lock is
     * free or already held by it — a worker's populate holds that lock
     * while its cascade may demand a registration that only the owner
     * thread can run, so the owner must never block on the lock inside
     * a helped populate while such a demand is outstanding.
     */
    private boolean helpOneTask() {
        if (POPULATE_EXECUTING.get() != null) {
            // Helping from inside a populate body (q-superchunk-port-0603):
            // never dispatch another POPULATED step from here. A nested
            // populate reached this way used to skip the start gate
            // entirely (seat-2 audit route 5); with the gate moved to
            // dispatch time the exclusion also keeps populate bodies
            // from nesting at all through the help path.
            return this.scheduling.executeOne(StatusAdvancingScheduler.TaskFilter.WORKER_NON_FINAL);
        }
        if (Thread.currentThread() == this.ownerThread) {
            if (this.scheduling.executeOne(StatusAdvancingScheduler.TaskFilter.MAIN)) {
                return true;
            }
            if (!this.genLock.isLocked() || this.genLock.isHeldByCurrentThread()) {
                return this.scheduling.executeOne(StatusAdvancingScheduler.TaskFilter.WORKER);
            }
            return false;
        }
        return this.scheduling.executeOne(StatusAdvancingScheduler.TaskFilter.WORKER);
    }

    /**
     * Submits POPULATED demand for a chunk and its loaded 3x3
     * neighbourhood. Called when a chunk becomes ACCESSIBLE (the moment
     * a neighbourhood can complete — the vanilla cascade's trigger
     * point), from the dormant path and from the inline fallback; never
     * from the provideChunk fast path. Submissions are deduplicated
     * against the holder's current status / outstanding demand.
     */
    private void submitPopulateAround(int x, int z) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                long key = ChunkPos.asLong(x + dx, z + dz);
                Chunk chunk = this.loadedChunks.get(key);
                if (chunk == null) {
                    continue;
                }
                ItemHolder<Long, Chunk, ChunkSystem> holder = this.scheduling.holder(key);
                if (holder == null) {
                    // Loaded outside the chunk system (direct loadChunk
                    // callers): adopt so decoration can be scheduled.
                    this.registeredChunks.put(key, chunk);
                    holder = this.scheduling.adopt(key, ChunkStage.ACCESSIBLE, chunk);
                }
                if (holder.getStatus().ordinal() >= ChunkStage.POPULATED.ordinal()
                        || holder.getTargetStatus().ordinal() >= ChunkStage.POPULATED.ordinal()) {
                    continue; // already populated, or a populate ticket is already outstanding
                }
                long ticketNs = System.nanoTime();
                if (this.populateTicketNanos.putIfAbsent(key, ticketNs) == null) {
                    STAT_POP_FIRST_TICKET_NS.accumulateAndGet(ticketNs,
                            (cur, cand) -> cur == 0L ? cand : Math.min(cur, cand));
                }
                this.scheduling.demandPopulate(key);
                this.cascadeSuppressed.remove(key);
                demandPopulateDependencies(x + dx, z + dz);
            }
        }
    }

    /**
     * Demand propagation for one freshly placed POPULATED ticket
     * (q-superchunk-port-0328): the ticket's gate needs its east /
     * south / south-east neighbours at ACCESSIBLE (see
     * {@link ChunkStage}). A neighbour that is already registered, or
     * already advancing to ACCESSIBLE under some ticket, needs nothing;
     * any other neighbour gets an explicit dependency ticket. This is
     * the propagation upstream FlowSched performs through dependencies,
     * restored here as owner-placed tickets because this port's
     * scheduler keeps dependencies as pure gates. Dependency chunks
     * register with their cascade suppressed (see {@link #register}),
     * so propagation cannot crawl past one ring: a dependency chunk
     * places no populate tickets, hence no further dependency tickets.
     */
    private void demandPopulateDependencies(int x, int z) {
        demandDependency(x + 1, z);
        demandDependency(x, z + 1);
        demandDependency(x + 1, z + 1);
    }

    private void demandDependency(int x, int z) {
        long key = ChunkPos.asLong(x, z);
        if (this.registeredChunks.containsKey(key)) {
            return;
        }
        ItemHolder<Long, Chunk, ChunkSystem> holder = this.scheduling.holder(key);
        if (holder != null
                && (holder.getStatus().ordinal() >= ChunkStage.ACCESSIBLE.ordinal()
                || holder.getTargetStatus().ordinal() >= ChunkStage.ACCESSIBLE.ordinal())) {
            return;
        }
        this.scheduling.demandDependency(key, ChunkStage.ACCESSIBLE);
        STAT_DEP_DEMANDED.incrementAndGet();
    }

    /** Submits BASE (materialisation) demand for the prefetch ring around a provided chunk. */
    private void submitRing(int x, int z) {
        if (this.ringRadius <= 0 || this.world.playerEntities.isEmpty()) {
            return;
        }
        for (int dx = -this.ringRadius; dx <= this.ringRadius; dx++) {
            for (int dz = -this.ringRadius; dz <= this.ringRadius; dz++) {
                int dist = Math.max(Math.abs(dx), Math.abs(dz));
                if (dist == 0) {
                    continue;
                }
                long key = ChunkPos.asLong(x + dx, z + dz);
                if (this.registeredChunks.containsKey(key) || this.loadedChunks.containsKey(key)) {
                    continue;
                }
                ItemHolder<Long, Chunk, ChunkSystem> holder = this.scheduling.holder(key);
                if (holder != null
                        && (holder.getStatus().ordinal() >= ChunkStage.BASE.ordinal()
                        || holder.getTargetStatus().ordinal() >= ChunkStage.BASE.ordinal())) {
                    continue;
                }
                this.scheduling.demandRing(key, dist, this.ringRadius);
            }
        }
    }

    // ------------------------------------------------------------------
    // tick hooks (server thread)
    // ------------------------------------------------------------------

    /** Drains queued main-thread (ACCESSIBLE) steps. Called at provider tick head. */
    public void onTickStart() {
        if (isAwaitingSpawnPrewarm()) {
            endSpawnPositionInit(this.world);
        }
        this.scheduling.drainMain(MAIN_DRAIN_BUDGET);
    }

    /**
     * Drains pending {@link ChunkStage#ACCESSIBLE} registration tasks on the
     * owner (server) thread before shutdown {@code saveChunks(true)} snapshots
     * {@code loadedChunks} (q-superchunk-port-0709, {@code only_off=23} fix).
     *
     * @return total number of MAIN registration tasks drained
     */
    public int drainPendingAccessibleForShutdown() {
        return drainPendingAccessibleForShutdown(SHUTDOWN_ACCESSIBLE_DRAIN_BUDGET_MS);
    }

    int drainPendingAccessibleForShutdown(long maxBudgetMs) {
        if (Thread.currentThread() != this.ownerThread) {
            return 0;
        }
        int drained = this.scheduling.drainMain(Integer.MAX_VALUE);
        if (!this.scheduling.hasPendingAccessible()) {
            if (drained > 0) {
                LOGGER.info("ChunkSystem: drained {} pending ACCESSIBLE registration(s) before shutdown save",
                        drained);
            }
            return drained;
        }
        long deadline = System.nanoTime() + Math.max(0L, maxBudgetMs) * 1_000_000L;
        while (this.scheduling.hasPendingAccessible() && System.nanoTime() < deadline) {
            int step = this.scheduling.drainMain(Integer.MAX_VALUE);
            drained += step;
            if (step == 0) {
                if (!this.scheduling.executeOne(StatusAdvancingScheduler.TaskFilter.WORKER_NON_FINAL)) {
                    LockSupport.parkNanos(50_000L);
                }
            }
        }
        drained += this.scheduling.drainMain(Integer.MAX_VALUE);
        if (drained > 0) {
            LOGGER.info("ChunkSystem: drained {} pending ACCESSIBLE registration(s) before shutdown save",
                    drained);
        }
        return drained;
    }

    /**
     * Reconciles holders with the provider's loaded set after the tick:
     * chunks that were unloaded are downgraded, and the materialised
     * prefetch cache is bounded. Called at provider tick return.
     */
    public void onTickEnd() {
        this.scheduling.reconcile(
                holder -> this.loadedChunks.get(holder.getKey()) != holder.getItem().get(),
                key -> {
                    this.registeredChunks.remove(key);
                    this.fromDisk.remove(key);
                    this.cascadeSuppressed.remove(key);
                    this.populateDeferred.remove(key);
                    this.populateBegan.remove(key);
                },
                BASE_CACHE_LIMIT,
                holder -> holder.getStatus() == ChunkStage.BASE);
        redemandDeferredPopulates();
        promoteSuppressedNearPlayers();
    }

    /**
     * Re-demand guarantee for deferred populates (q-superchunk-port-0531,
     * defect confirmed by audit q-superchunk-port-0529). A nested
     * populate that found its region busy deferred with a
     * {@link StatusAbortException}; the scheduler's downgrade then
     * completed its tickets exceptionally and removed its holder, and
     * no path re-triggered it in the steady state: the loaded-hit in
     * {@link #provideChunk} places no scheduler work, the chunk is in
     * no suppressed set, and the only cascade trigger is a neighbour's
     * fresh registration. The chunk stayed loaded and unpopulated, and
     * neighbours whose POPULATED gate depends on it at ACCESSIBLE
     * stayed queued behind the absent holder.
     *
     * <p>Once per tick this scan walks the bounded deferred set (see
     * {@link #populateDeferred}) and re-places demand through
     * {@link #submitPopulateAround}, which already handles every state
     * the downgrade can leave behind: a missing holder is re-adopted
     * at ACCESSIBLE (which is also what un-stalls the neighbours'
     * gates — dependency satisfaction is re-evaluated by key against
     * the live holder map), and a fresh POPULATED ticket plus its gate
     * dependency tickets are placed. An entry leaves the set as soon
     * as a populate ticket is outstanding again; if the region is
     * still busy the stage defers again and re-records the key, so the
     * retry cadence is one attempt per tick per deferred chunk, never
     * a spin inside a tick.
     */
    private void redemandDeferredPopulates() {
        if (this.populateDeferred.isEmpty()) {
            return;
        }
        for (Long boxedKey : this.populateDeferred) {
            long key = boxedKey;
            Chunk chunk = this.loadedChunks.get(key);
            if (chunk == null) {
                // Unloaded since the defer: the next load re-registers
                // it and fires the normal cascade.
                this.populateDeferred.remove(key);
                continue;
            }
            ItemHolder<Long, Chunk, ChunkSystem> holder = this.scheduling.holder(key);
            if (holder != null
                    && (holder.getStatus().ordinal() >= ChunkStage.POPULATED.ordinal()
                    || holder.getTargetStatus().ordinal() >= ChunkStage.POPULATED.ordinal())) {
                this.populateDeferred.remove(key);
                continue; // populated, or a populate ticket is already outstanding again
            }
            int x = (int) key;
            int z = (int) (key >> 32);
            submitPopulateAround(x, z);
            ItemHolder<Long, Chunk, ChunkSystem> after = this.scheduling.holder(key);
            if (after != null && after.getTargetStatus().ordinal() >= ChunkStage.POPULATED.ordinal()) {
                this.populateDeferred.remove(key);
                STAT_POPULATE_DEFER_RECOVERED.incrementAndGet();
            }
        }
    }

    /** Deferred populates still awaiting re-demand (diagnostics). */
    public int deferredPopulateCount() {
        return this.populateDeferred.size();
    }

    /**
     * Genuine-demand promotion for dependency-only registrations
     * (q-superchunk-port-0331). A chunk registered solely as a POPULATED
     * gate dependency had its cascade suppressed at registration; if it
     * is later demanded for real, the loaded-hit in
     * {@link #provideChunk} returns it as-is (no scheduler work may live
     * on that path — q-0328 showed tick touches through it make the
     * frontier self-propagating), so without a discrete trigger it would
     * stay unpopulated until unload.
     *
     * <p>The trigger used here is player presence, checked once per
     * tick on the server thread against the bounded suppressed set
     * only: a suppressed chunk within the server view distance of any
     * player is exactly a chunk vanilla's player chunk map is providing
     * and watching — genuine demand, distinguishable from the block /
     * provideChunk touches that defeated the owed-cascade shape.
     * Promotion places the same tickets a genuine registration would
     * (a POPULATED ticket plus its gate dependency tickets) and drops
     * the chunk from the suppressed set, so it fires exactly once.
     * With no players online nothing is promoted, so playerless
     * prewarm / bench shapes keep the bounded registration profile.
     */
    private void promoteSuppressedNearPlayers() {
        if (this.cascadeSuppressed.isEmpty() || this.world.playerEntities.isEmpty()) {
            return;
        }
        if (this.world.getMinecraftServer() == null
                || this.world.getMinecraftServer().getPlayerList() == null) {
            return;
        }
        int viewDistance = this.world.getMinecraftServer().getPlayerList().getViewDistance();
        for (Long key : this.cascadeSuppressed) {
            int x = (int) key.longValue();
            int z = (int) (key.longValue() >> 32);
            boolean demanded = false;
            for (net.minecraft.entity.player.EntityPlayer player : this.world.playerEntities) {
                if (withinViewDistance(player.chunkCoordX, player.chunkCoordZ, x, z, viewDistance)) {
                    demanded = true;
                    break;
                }
            }
            if (!demanded) {
                continue;
            }
            ItemHolder<Long, Chunk, ChunkSystem> holder = this.scheduling.holder(key);
            if (holder == null
                    || holder.getStatus().ordinal() >= ChunkStage.POPULATED.ordinal()
                    || holder.getTargetStatus().ordinal() >= ChunkStage.POPULATED.ordinal()) {
                this.cascadeSuppressed.remove(key);
                continue;
            }
            if (this.cascadeSuppressed.remove(key)) {
                this.scheduling.demandPopulate(key);
                demandPopulateDependencies(x, z);
                STAT_DEP_PROMOTED.incrementAndGet();
            }
        }
    }

    /** Chebyshev view-distance test: is chunk {@code (cx, cz)} watched from player chunk {@code (px, pz)}? */
    static boolean withinViewDistance(int px, int pz, int cx, int cz, int viewDistance) {
        return Math.max(Math.abs(cx - px), Math.abs(cz - pz)) <= viewDistance;
    }

    // ------------------------------------------------------------------
    // stage implementations (called by ChunkStage)
    // ------------------------------------------------------------------

    /** BASE: disk load or terrain generation. Runs on workers / helping threads. */
    CompletableFuture<Void> materialize(ItemHolder<Long, Chunk, ChunkSystem> holder) {
        if (STAT_MATERIALIZE_THREAD_LOGGED.compareAndSet(false, true)) {
            LOGGER.info("ChunkSystem BASE stage executing on thread {} (parallel generation evidence)",
                    Thread.currentThread().getName());
        }
        if (Thread.currentThread().getName().startsWith("SuperChunk-ChunkSystem")
                && STAT_MATERIALIZE_WORKER_LOGGED.compareAndSet(false, true)) {
            LOGGER.info("ChunkSystem BASE stage executing on worker thread {} (background generation evidence)",
                    Thread.currentThread().getName());
        }
        long key = holder.getKey();
        int x = (int) key;
        int z = (int) (key >> 32);
        try {
            Chunk registered = this.registeredChunks.get(key);
            if (registered != null) {
                holder.getItem().set(registered);
                return CompletableFuture.completedFuture(null);
            }
            // Fast-path brand-new chunks: if the region header says the chunk
            // does not exist on disk, skip the AsyncAnvilIo thread hop and
            // CompletableFuture chain completely.
            if (!this.chunkLoader.isChunkGeneratedAt(x, z)) {
                return finishMaterialize(holder, key, x, z, null);
            }
            if (SuperChunkMod.config().asyncChunkIo()) {
                // Async IO leg (q-superchunk-port-0249): the disk half runs
                // on the AsyncAnvilIo executor and this stage's future only
                // completes when the bytes have landed, so the scheduler
                // worker that ran this stage is released for other chunks
                // instead of blocking on the region read. The generation
                // half then runs on the IO thread under the same genLock
                // discipline the workers use. Off by default
                // (chunkio.async): the synchronous shape below stays the
                // measured default.
                int threads = Math.max(1, SuperChunkMod.config().worldgenThreads());
                return AsyncAnvilIo.get(threads)
                        .submit(() -> loadFromDiskOrNull(x, z))
                        .thenCompose(loaded -> finishMaterialize(holder, key, x, z, loaded))
                        .exceptionally(err -> {
                            Throwable cause = err;
                            while (cause instanceof CompletionException && cause.getCause() != null) {
                                cause = cause.getCause();
                            }
                            throw new CompletionException(cause);
                        });
            }
            return finishMaterialize(holder, key, x, z, loadFromDiskOrNull(x, z));
        } catch (Throwable t) {
            return CompletableFuture.failedFuture(t);
        }
    }

    /**
     * The disk half of BASE: the generated-at probe plus the chunk read,
     * with load failures logged and folded to null exactly like vanilla
     * loadChunkFromFile (a null result means "generate instead"). For
     * the Anvil loader this uses the worker-safe half of vanilla
     * loadChunk — loadChunk__Async reads the NBT and constructs the
     * Chunk WITHOUT spawning its entities — and stashes the root
     * compound in fromDisk; the entity half is live-state work (the
     * threading bundle's AsyncCatcher guards it to the server thread)
     * and runs deferred in register(), the same split Forge's own
     * ChunkIOExecutor uses for async loads. Other loaders keep the
     * plain loadChunk call.
     */
    private Chunk loadFromDiskOrNull(int x, int z) {
        if (!this.chunkLoader.isChunkGeneratedAt(x, z)) {
            return null;
        }
        long key = ChunkPos.asLong(x, z);
        try {
            if (this.chunkLoader instanceof AnvilChunkLoader anvil) {
                Object[] data = anvil.loadChunk__Async(this.world, x, z);
                if (data == null) {
                    return null;
                }
                this.fromDisk.put(key, (NBTTagCompound) data[1]);
                return (Chunk) data[0];
            }
            Chunk chunk = this.chunkLoader.loadChunk(this.world, x, z);
            if (chunk != null) {
                this.fromDisk.put(key, NO_ENTITY_DATA);
            }
            return chunk;
        } catch (Exception e) {
            // Vanilla loadChunkFromFile logs and falls through to generation.
            LOGGER.error("Couldn't load chunk", e);
            return null;
        }
    }

    /**
     * The second half of BASE: adopts a disk-loaded chunk, or generates
     * under the per-generator lock when the disk half came back empty.
     */
    private CompletableFuture<Void> finishMaterialize(ItemHolder<Long, Chunk, ChunkSystem> holder,
            long key, int x, int z, Chunk loaded) {
        if (loaded != null) {
            holder.getItem().set(loaded);
            // The fromDisk stash was already recorded by loadFromDiskOrNull.
            STAT_FROM_DISK.incrementAndGet();
            return CompletableFuture.completedFuture(null);
        }
        if (this.parallelOverworld != null) {
            Chunk registered = this.registeredChunks.get(key);
            if (registered != null) {
                holder.getItem().set(registered);
                return CompletableFuture.completedFuture(null);
            }
            Chunk chunk;
            try {
                // Under gpu.enabled this fills the prefetch store (entries
                // keyed to the canonical generator, consumable by the
                // parallel worker clones) before the parallel CPU/GPU
                // generation below — replacing the old shape where enabling
                // the GPU disabled ParallelOverworldGenerator entirely and
                // serialised all of BASE under genLock (q-0306).
                synchronized (this.gpuPrefetchLock) {
                    tryBatchPrefetchGpu(x, z);
                }
                chunk = this.parallelOverworld.generateChunk(x, z);
            } catch (Throwable t) {
                return CompletableFuture.failedFuture(generationCrash(t, x, z));
            }
            if (chunk == null) {
                return CompletableFuture.failedFuture(new IllegalStateException(
                        "Chunk generator returned null for (" + x + ", " + z + ")"));
            }
            holder.getItem().set(chunk);
            STAT_GENERATED.incrementAndGet();
            return CompletableFuture.completedFuture(null);
        }
        lockGenSafely();
        try {
            Chunk registered = this.registeredChunks.get(key);
            if (registered != null) {
                holder.getItem().set(registered);
                return CompletableFuture.completedFuture(null);
            }
            tryBatchPrefetchGpu(x, z);
            Chunk chunk;
            try {
                chunk = this.generator.generateChunk(x, z);
            } catch (Throwable t) {
                // Mirrored from vanilla provideChunk; a demand waiter
                // rethrows this on the server thread, background ring
                // failures only fail their ticket.
                return CompletableFuture.failedFuture(generationCrash(t, x, z));
            } finally {
                this.hasLastGen = true;
                this.lastGenX = x;
                this.lastGenZ = z;
            }
            if (chunk == null) {
                return CompletableFuture.failedFuture(new IllegalStateException(
                        "Chunk generator returned null for (" + x + ", " + z + ")"));
            }
            holder.getItem().set(chunk);
            STAT_GENERATED.incrementAndGet();
            return CompletableFuture.completedFuture(null);
        } finally {
            unlockGenSafely();
        }
    }

    /** ACCESSIBLE: registration + onLoad. Main thread only (enforced by the stage). */
    CompletableFuture<Void> register(ItemHolder<Long, Chunk, ChunkSystem> holder) {
        long key = holder.getKey();
        int x = (int) key;
        int z = (int) (key >> 32);
        try {
            Chunk chunk = holder.getItem().get();
            if (chunk == null) {
                return CompletableFuture.failedFuture(
                        new StatusAbortException("no materialised chunk for (" + x + ", " + z + ")"));
            }
            Chunk existing = this.loadedChunks.get(key);
            if (existing != null) {
                // Vanilla code registered a chunk for this position while
                // the scheduler was materialising its own; adopt the
                // registered object (its onLoad already ran there, and
                // the vanilla path ran its populate inline, so no
                // cascade is owed — just drop the dependency marker).
                if (existing != chunk) {
                    holder.getItem().set(existing);
                }
                this.registeredChunks.put(key, existing);
                this.fromDisk.remove(key);
                this.scheduling.consumeDependencyOnly(key);
                return CompletableFuture.completedFuture(null);
            }
            // Publish BEFORE the deferred entity load: loadEntities adds
            // tile entities, and their callbacks (Pulsar's tile-entity
            // support cache reads world block states) re-enter
            // provideChunk for this very position. With the chunk already
            // in the loaded map that re-entry returns at once; without it
            // the nested call demands this holder's own ACCESSIBLE future
            // and the server thread deadlocks against itself (observed
            // live: watchdog fallback recursing through loadChunk ->
            // loadEntities -> provideChunk until the driver timeout).
            this.loadedChunks.put(key, chunk);
            this.registeredChunks.put(key, chunk);
            NBTTagCompound diskData = this.fromDisk.remove(key);
            if (diskData != null) {
                // The disk half of vanilla loadChunkFromFile, kept on the
                // server thread next to registration: first the entity
                // load deferred from materialize (vanilla loadChunk runs
                // it inside the load), then the provider-side fixups. A
                // broken saved entity must not fault the whole upgrade —
                // FML's own stance is to drop the entity and keep the
                // chunk — so failures are logged and registration
                // continues without them.
                if (diskData != NO_ENTITY_DATA && this.chunkLoader instanceof AnvilChunkLoader anvil) {
                    try {
                        anvil.loadEntities(this.world, diskData.getCompoundTag("Level"), chunk);
                    } catch (Exception e) {
                        LOGGER.error("Couldn't load entities of chunk ({}, {}); "
                                + "continuing without them", x, z, e);
                    }
                }
                chunk.setLastSaveTime(this.world.getTotalWorldTime());
                this.generator.recreateStructures(chunk, x, z);
            }
            SuperChunkDiag.recordK2OnLoad(SuperChunkDiag.ONLOAD_REGISTER,
                    Thread.currentThread() == this.ownerThread);
            chunk.onLoad();
            STAT_REGISTERED.incrementAndGet();
            if (this.scheduling.consumeDependencyOnly(key)) {
                // Dependency-only registration: this chunk was loaded
                // solely so a neighbour's POPULATED gate can open. Do
                // NOT fire the populate cascade for it — that is what
                // keeps demand propagation bounded to one ring (the
                // chunk places no populate tickets, so its own gate
                // never demands a further ring), mirroring vanilla,
                // where a frontier chunk outside the provided area is
                // simply never decorated. The scheduler's dependency
                // machinery wakes the waiting neighbour on its own.
                // The suppression is permanent for this registration:
                // an owed-cascade release on later provideChunk touches
                // was tried and removed the same day — world ticking
                // touches loaded frontier chunks constantly, so the
                // release made the frontier self-propagating (bench
                // q-superchunk-port-0328). If the position is later
                // demanded for real it is re-registered after unload,
                // receives a populate ticket from a neighbour's
                // cascade like any other loaded chunk, or is promoted
                // by the tick-end player-presence scan
                // (promoteSuppressedNearPlayers, q-superchunk-port-0331)
                // when a player actually comes within view distance.
                this.cascadeSuppressed.add(key);
                STAT_DEP_SUPPRESSED.incrementAndGet();
            } else {
                // The neighbourhood may have just completed: this is the
                // cascade trigger point (see submitPopulateAround).
                submitPopulateAround(x, z);
            }
            return CompletableFuture.completedFuture(null);
        } catch (Throwable t) {
            return CompletableFuture.failedFuture(t);
        }
    }

    /** POPULATED: the vanilla cascade for this chunk. Runs on workers / helping threads. */
    CompletableFuture<Void> runPopulate(ItemHolder<Long, Chunk, ChunkSystem> holder) {
        if (STAT_POPULATE_THREAD_LOGGED.compareAndSet(false, true)) {
            LOGGER.info("ChunkSystem POPULATED stage executing on thread {} (parallel decoration evidence)",
                    Thread.currentThread().getName());
        }
        long key = holder.getKey();
        int x = (int) key;
        int z = (int) (key >> 32);
        long popStartNs = System.nanoTime();
        Long ticketNs = this.populateTicketNanos.remove(key);
        if (ticketNs != null) {
            long waitNs = popStartNs - ticketNs;
            STAT_POP_TICKET_WAIT_NS.addAndGet(waitNs);
            STAT_POP_TICKET_WAIT_MAX_NS.accumulateAndGet(waitNs, Math::max);
        }
        STAT_POP_FIRST_START_NS.accumulateAndGet(popStartNs,
                (cur, cand) -> cur == 0L ? cand : Math.min(cur, cand));
        Chunk chunk = holder.getItem().get();
        if (chunk == null || this.registeredChunks.get(key) != chunk) {
            return CompletableFuture.failedFuture(
                    new StatusAbortException("chunk (" + x + ", " + z + ") unloaded before populate"));
        }
        if (this.parallelOverworld != null) {
            // No start gate here (q-superchunk-port-0603): the populate
            // start order is enforced at dispatch time by
            // ChunkStage.POPULATED.isDispatchReady, so by the time this
            // body runs every blocking predecessor has already
            // completed POPULATED. The region lock below now only
            // serialises bodies whose write sets actually overlap.
            long lockStartNs = System.nanoTime();
            int[] stripes;
            if (POPULATE_EXECUTING.get() != null) {
                // Nested populate on a thread already inside a populate
                // body: never block on the region lock (see the
                // POPULATE_EXECUTING note). tryLock succeeds immediately
                // for stripes this thread already holds (ReentrantLock)
                // and for free regions; a busy foreign region defers
                // this populate instead of deadlocking against its
                // holder, which may be waiting on a structure monitor
                // held by this thread's outer populate.
                stripes = this.populateRegionLock.tryLockRegion(x, z);
                if (stripes == null) {
                    STAT_POPULATE_NESTED_DEFERRALS.incrementAndGet();
                    // The StatusAbortException downgrades the holder
                    // away (tickets completed exceptionally, holder
                    // removed), and in the steady state nothing ever
                    // re-triggers this chunk's populate (audit
                    // q-superchunk-port-0529). Record the defer so the
                    // tick-end scan re-demands it (q-superchunk-port-0531).
                    this.populateDeferred.add(key);
                    return CompletableFuture.failedFuture(new StatusAbortException(
                            "nested populate of (" + x + ", " + z + ") deferred: region busy"));
                }
            } else if (Thread.currentThread() == this.ownerThread) {
                while ((stripes = this.populateRegionLock.tryLockRegion(x, z)) == null) {
                    if (!this.scheduling.executeOne(StatusAdvancingScheduler.TaskFilter.MAIN)) {
                        LockSupport.parkNanos(50_000L);
                    }
                }
            } else if (POPULATE_LOCK_HELPING.get() != null) {
                // Nested populate reached by helping: do not recurse into
                // the help loop; the outer loop already keeps this thread
                // productive, so blocking here is bounded by one holder.
                stripes = this.populateRegionLock.lockRegion(x, z);
            } else {
                // Candidate 1: workers previously blocked idle on the 9
                // stripe locks. Use tryLock and, while waiting, help run
                // other ready scheduler tasks (helpOneTask picks WORKER
                // tasks for non-owner threads) — those may be populates
                // with disjoint stripes, so the worker stays productive
                // instead of parking on a contended neighbourhood. The 3x3
                // exclusion guarantee is unchanged; only scheduling changes.
                POPULATE_LOCK_HELPING.set(Boolean.TRUE);
                try {
                    while ((stripes = this.populateRegionLock.tryLockRegion(x, z)) == null) {
                        if (helpOneTask()) {
                            STAT_POPULATE_LOCK_HELPED.incrementAndGet();
                        } else {
                            LockSupport.parkNanos(50_000L);
                        }
                    }
                } finally {
                    POPULATE_LOCK_HELPING.remove();
                }
            }
            STAT_POP_LOCK_WAIT_NS.addAndGet(System.nanoTime() - lockStartNs);
            ChunkPos prevPopulating = dev.superchunk.worldgen.CascadingPopulatingState.get();
            Boolean prevExecuting = POPULATE_EXECUTING.get();
            POPULATE_EXECUTING.set(Boolean.TRUE);
            try {
                if (this.registeredChunks.get(key) != chunk) {
                    return CompletableFuture.failedFuture(
                            new StatusAbortException("chunk (" + x + ", " + z + ") unloaded before populate"));
                }
                this.populateBegan.add(key);
                timedPopulate(chunk, this.parallelOverworld.workerGenerator());
                STAT_POPULATE_RUNS.incrementAndGet();
                return CompletableFuture.completedFuture(null);
            } catch (Throwable t) {
                return CompletableFuture.failedFuture(t);
            } finally {
                if (prevExecuting == null) {
                    POPULATE_EXECUTING.remove();
                } else {
                    POPULATE_EXECUTING.set(prevExecuting);
                }
                dev.superchunk.worldgen.CascadingPopulatingState.set(prevPopulating);
                this.populateRegionLock.unlockRegion(stripes);
            }
        }
        lockGenSafely();
        Boolean prevExecutingSerial = POPULATE_EXECUTING.get();
        POPULATE_EXECUTING.set(Boolean.TRUE);
        try {
            if (this.registeredChunks.get(key) != chunk) {
                return CompletableFuture.failedFuture(
                        new StatusAbortException("chunk (" + x + ", " + z + ") unloaded before populate"));
            }
            this.populateBegan.add(key);
            timedPopulate(chunk, this.generator);
            STAT_POPULATE_RUNS.incrementAndGet();
            return CompletableFuture.completedFuture(null);
        } catch (Throwable t) {
            return CompletableFuture.failedFuture(t);
        } finally {
            if (prevExecutingSerial == null) {
                POPULATE_EXECUTING.remove();
            } else {
                POPULATE_EXECUTING.set(prevExecutingSerial);
            }
            unlockGenSafely();
        }
    }

    /**
     * The populate start order as a dispatch-time gate
     * (q-superchunk-port-0603): true when every blocking predecessor
     * of the chunk at {@code key} (see {@link PopulateOrder#predecessors})
     * has completed POPULATED, so this chunk's populate may be
     * dispatched. Consulted by {@code ChunkStage.POPULATED}'s
     * {@code isDispatchReady} under the scheduler lock on every poll;
     * cheap and non-blocking.
     *
     * <p>Why completion, not the old "has begun": the 0567 gate waited
     * for predecessors to <em>begin</em> and relied on the region lock
     * to serialise the bodies — but its helping fallback let helped
     * populates skip the gate, so begin-order was never actually
     * enforced (seat-2 audit qp-sc0602-0639 route 1). Completion-first
     * makes the write order of every intersecting populate pair a pure
     * function of {@link PopulateOrder}: predecessor completes (all
     * its writes landed, region stripes released) before the successor
     * is even dispatched. The predecessor relation follows the total
     * order strictly, so the gate graph is acyclic and the minimal
     * uncompleted chunk is always dispatchable (no deadlock); wavefront
     * parallelism is preserved because chunks on one wavefront
     * (x + 2z constant) never block each other.
     *
     * <p>Liveness: a block episode longer than
     * {@link #POPULATE_ORDER_GATE_WATCHDOG_NANOS} is counted in
     * {@link #STAT_POPULATE_ORDER_GATE_TIMEOUTS} and the chunk is
     * dispatched unordered, so a wedged predecessor degrades
     * determinism observably instead of stalling decoration forever.
     */
    public boolean isPopulateOrderReady(long key) {
        if (isAwaitingSpawnPrewarm()) {
            return false;
        }
        int x = (int) key;
        int z = (int) (key >> 32);
        for (long predecessorKey : PopulateOrder.predecessors(x, z)) {
            if (isPopulatePredecessorBlocking(predecessorKey)) {
                long now = System.nanoTime();
                Long since = this.populateOrderBlockSince.putIfAbsent(key, now);
                if (this.populateOrderBlockCounted.add(key)) {
                    STAT_POPULATE_ORDER_GATE_WAITS.incrementAndGet();
                }
                if (since != null && now - since > POPULATE_ORDER_GATE_WATCHDOG_NANOS) {
                    STAT_POPULATE_ORDER_GATE_TIMEOUTS.incrementAndGet();
                    LOGGER.warn("Populate dispatch gate for ({}, {}) gave up waiting for predecessor ({}, {}); "
                                    + "dispatching unordered (dispatch-gate timeout #{})",
                            x, z, PopulateOrder.unpackX(predecessorKey), PopulateOrder.unpackZ(predecessorKey),
                            STAT_POPULATE_ORDER_GATE_TIMEOUTS.get());
                    clearPopulateOrderBlock(key, now);
                    return true;
                }
                return false;
            }
        }
        Long since = this.populateOrderBlockSince.get(key);
        if (since != null) {
            clearPopulateOrderBlock(key, System.nanoTime());
        }
        return true;
    }

    private void clearPopulateOrderBlock(long key, long now) {
        Long since = this.populateOrderBlockSince.remove(key);
        if (since != null) {
            STAT_POPULATE_ORDER_GATE_WAIT_NS.addAndGet(now - since);
        }
        this.populateOrderBlockCounted.remove(key);
    }

    /**
     * True while the predecessor at {@code predecessorKey} must still
     * complete POPULATED before its successor may be dispatched
     * (q-superchunk-port-0603, seat-2 audit routes 2 and 3):
     * <ul>
     *   <li>a deferred populate (nested tryLock abort, holder
     *       downgraded away) whose chunk is still loaded — the old
     *       gate read the missing holder as "settled" and let the
     *       successor run first;</li>
     *   <li>a holder that has not reached POPULATED but carries
     *       demand at or above POPULATED;</li>
     *   <li>a prewarmed (spawn-grid) position with no holder yet —
     *       its populate demand is certain to arrive;</li>
     *   <li>a holder with genuine (non-dependency-only,
     *       non-cascade-suppressed) demand progressing at ACCESSIBLE
     *       or above.</li>
     * </ul>
     * Everything else — never demanded, already populated,
     * dependency-only or cascade-suppressed frontier — never blocks:
     * it is not part of this cascade round's writer set.
     */
    private boolean isPopulatePredecessorBlocking(long predecessorKey) {
        if (this.populateDeferred.contains(predecessorKey)
                && this.registeredChunks.containsKey(predecessorKey)) {
            return true;
        }
        ItemHolder<Long, Chunk, ChunkSystem> holder = this.scheduling.holder(predecessorKey);
        if (holder != null && holder.getStatus().ordinal() >= ChunkStage.POPULATED.ordinal()) {
            return false;
        }
        if (holder != null && holder.getTargetStatus().ordinal() >= ChunkStage.POPULATED.ordinal()) {
            return true;
        }
        if (this.scheduling.isPrewarmed(predecessorKey)) {
            return true;
        }
        return holder != null
                && holder.getTargetStatus().ordinal() >= ChunkStage.ACCESSIBLE.ordinal()
                && !this.scheduling.isDependencyOnly(predecessorKey)
                && !this.cascadeSuppressed.contains(predecessorKey);
    }

    /**
     * Runs one {@code Chunk.populate} cascade under the populate-phase
     * instrumentation (q-superchunk-port-0329): execution wall time,
     * concurrency high-water mark, owner-thread share and the phase
     * end marker. Pure observation; no behavioural change.
     */
    private void timedPopulate(Chunk chunk, IChunkGenerator generator) {
        int inflight = POP_EXEC_INFLIGHT.incrementAndGet();
        STAT_POP_EXEC_CONC_MAX.accumulateAndGet(inflight, Math::max);
        long execStartNs = System.nanoTime();
        try {
            chunk.populate(this.provider, generator);
        } finally {
            long endNs = System.nanoTime();
            long execNs = endNs - execStartNs;
            STAT_POP_EXEC_NS.addAndGet(execNs);
            STAT_POP_EXEC_MAX_NS.accumulateAndGet(execNs, Math::max);
            POP_EXEC_INFLIGHT.decrementAndGet();
            if (Thread.currentThread() == this.ownerThread) {
                STAT_POP_EXEC_OWNER.incrementAndGet();
            }
            STAT_POP_LAST_END_NS.accumulateAndGet(endNs, Math::max);
        }
    }

    /**
     * Acquires {@link #genLock} without deadlocking the server thread: if the
     * owner (server) thread contends with a worker holding {@code genLock}
     * (whose populate cascade may be waiting on a MAIN-thread registration),
     * the owner drains queued MAIN tasks while waiting instead of blocking
     * blindly. Also sets {@link OverworldGpuTerrain#setGenLockHeld(boolean)}
     * so single-chunk GPU calls bypass immediately instead of waiting out the
     * accumulation window.
     */
    private void lockGenSafely() {
        if (Thread.currentThread() == this.ownerThread) {
            while (!this.genLock.tryLock()) {
                if (!this.scheduling.executeOne(StatusAdvancingScheduler.TaskFilter.MAIN)) {
                    LockSupport.parkNanos(50_000L);
                }
            }
        } else {
            this.genLock.lock();
        }
        OverworldGpuTerrain.setGenLockHeld(true);
    }

    private void unlockGenSafely() {
        this.genLock.unlock();
        if (!this.genLock.isHeldByCurrentThread()) {
            OverworldGpuTerrain.setGenLockHeld(false);
        }
    }

    /**
     * Dispatches a Vulkan GPU terrain batch for {@code (x, z)} plus queued
     * ungenerated chunks (and sequential stride neighbours when walking a
     * grid such as spawn generation, pregen, or straight-line flight).
     * Caller holds {@link #genLock}.
     */
    private void tryBatchPrefetchGpu(int x, int z) {
        if (!(this.generator instanceof ChunkGeneratorOverworld overworld)
                || overworld.getClass() != ChunkGeneratorOverworld.class) {
            return;
        }
        GpuConfig gpu = SuperChunkMod.config().gpuConfig();
        if (!gpu.enabled() || !VkComputeBackend.isFp64() || OverworldGpuTerrain.hasPrecomputed(x, z)) {
            return;
        }
        int limit = Math.max(GpuTerrainBatcher.MIN_EFFICIENT_BATCH_CHUNKS,
                Math.min(gpu.batchLimit(), 32));
        List<int[]> positions = new ArrayList<>(limit);
        Set<Long> seen = new HashSet<>(limit * 2);
        long selfKey = ChunkPos.asLong(x, z);
        positions.add(new int[]{x, z});
        seen.add(selfKey);

        // 1. Collect pending EMPTY -> BASE holders already queued in the scheduler.
        for (Long hKey : this.scheduling.scheduler().holderKeys()) {
            if (positions.size() >= limit) {
                break;
            }
            if (!seen.add(hKey)) {
                continue;
            }
            if (this.registeredChunks.containsKey(hKey) || this.fromDisk.containsKey(hKey)) {
                continue;
            }
            ItemHolder<Long, Chunk, ChunkSystem> h = this.scheduling.holder(hKey);
            if (h == null || h.getStatus() != ChunkStage.EMPTY
                    || h.getTargetStatus().ordinal() < ChunkStage.BASE.ordinal()) {
                continue;
            }
            int hx = (int) hKey.longValue();
            int hz = (int) (hKey.longValue() >> 32);
            if (OverworldGpuTerrain.hasPrecomputed(hx, hz) || this.chunkLoader.isChunkGeneratedAt(hx, hz)) {
                continue;
            }
            positions.add(new int[]{hx, hz});
        }

        // 2. If still below batch limit and a unit stride was observed (e.g. spawn
        //    grid, pregen, or straight-line flight), batch ahead along that stride.
        //    This only caches lightweight GPU heightmap/primer arrays; it does not
        //    instantiate or populate unused Chunk objects.
        if (positions.size() < limit && this.hasLastGen) {
            int dx = x - this.lastGenX;
            int dz = z - this.lastGenZ;
            if (Math.abs(dx) + Math.abs(dz) == 1) {
                int stepLimit = Math.min(limit, 16);
                for (int i = 1; i < stepLimit && positions.size() < stepLimit; i++) {
                    int nx = x + dx * i;
                    int nz = z + dz * i;
                    long nKey = ChunkPos.asLong(nx, nz);
                    if (!seen.add(nKey)) {
                        continue;
                    }
                    if (this.registeredChunks.containsKey(nKey)
                            || this.loadedChunks.containsKey(nKey)
                            || this.fromDisk.containsKey(nKey)
                            || OverworldGpuTerrain.hasPrecomputed(nx, nz)
                            || this.chunkLoader.isChunkGeneratedAt(nx, nz)) {
                        continue;
                    }
                    positions.add(new int[]{nx, nz});
                }
            }
        }

        if (positions.size() >= GpuTerrainBatcher.MIN_EFFICIENT_BATCH_CHUNKS) {
            OverworldGpuTerrain.batchPrefetchTerrain(overworld, positions);
        }
    }

    // ------------------------------------------------------------------
    // vanilla inline fallback (server thread)
    // ------------------------------------------------------------------

    /**
     * The vanilla inline fallback, restricted to the owner (server)
     * thread: its disk half is the full {@code loadChunk}, whose entity
     * phase the threading bundle's AsyncCatcher guards to the server
     * thread, so running it on a scheduler worker (a populate cascade
     * demanding a neighbour whose ticket aborted) trips the catcher and
     * would load entities off-thread. Off-thread callers instead get
     * the abort propagated: the calling stage's future faults and the
     * cascade re-triggers when the neighbourhood next completes, which
     * is the self-healing path the scheduler already implements.
     */
    private Chunk inlineFallback(int x, int z) {
        if (Thread.currentThread() != this.ownerThread) {
            throw new StatusAbortException("inline fallback for (" + x + ", " + z
                    + ") is server-thread only; aborting the off-thread demand instead");
        }
        return vanillaInlineProvide(x, z);
    }

    /**
     * Positions this thread is currently loading through the inline
     * fallback. loadChunk's entity phase can re-enter provideChunk for
     * the very position being loaded; the demand for it can only complete
     * after this load returns, so a nested demand would wait out the
     * watchdog and recurse into another inline load without bound. The
     * nested call is served an empty chunk instead (block reads see air,
     * which is the conservative answer for support checks).
     */
    private final ThreadLocal<java.util.Set<Long>> inlineLoads = ThreadLocal.withInitial(java.util.HashSet::new);

    /** The vanilla provideChunk body, used by the watchdog/abort fallbacks. */
    private Chunk vanillaInlineProvide(int x, int z) {
        Chunk chunk = this.provider.getLoadedChunk(x, z);
        if (chunk != null) {
            return chunk;
        }
        long key0 = ChunkPos.asLong(x, z);
        this.inlineLoads.get().add(key0);
        try {
            return vanillaInlineProvideGuarded(x, z);
        } finally {
            this.inlineLoads.get().remove(key0);
        }
    }

    private Chunk vanillaInlineProvideGuarded(int x, int z) {
        Chunk chunk = loadFromFileInline(x, z);
        if (chunk == null) {
            lockGenSafely();
            try {
                try {
                    chunk = this.generator.generateChunk(x, z);
                } catch (Throwable t) {
                    throw generationCrash(t, x, z);
                }
            } finally {
                unlockGenSafely();
            }
        }
        if (chunk != null) {
            long key = ChunkPos.asLong(x, z);
            this.loadedChunks.put(key, chunk);
            this.registeredChunks.put(key, chunk);
            SuperChunkDiag.recordK2OnLoad(SuperChunkDiag.ONLOAD_FALLBACK,
                    Thread.currentThread() == this.ownerThread);
            chunk.onLoad();
            this.scheduling.adopt(key, ChunkStage.ACCESSIBLE, chunk);
            chunk.populate(this.provider, this.generator);
            if (chunk.isTerrainPopulated()) {
                this.scheduling.adopt(key, ChunkStage.POPULATED, chunk);
            }
            submitRing(x, z);
        }
        return chunk;
    }

    /** Vanilla {@code loadChunkFromFile}: disk load + structure recreation, errors logged to null. */
    private Chunk loadFromFileInline(int x, int z) {
        try {
            Chunk chunk = this.chunkLoader.loadChunk(this.world, x, z);
            if (chunk != null) {
                chunk.setLastSaveTime(this.world.getTotalWorldTime());
                this.generator.recreateStructures(chunk, x, z);
            }
            return chunk;
        } catch (Exception e) {
            LOGGER.error("Couldn't load chunk", e);
            return null;
        }
    }

    private ReportedException generationCrash(Throwable t, int x, int z) {
        CrashReport report = CrashReport.makeCrashReport(t, "Exception generating new chunk");
        CrashReportCategory category = report.makeCategory("Chunk to be generated");
        category.addDetail("Location", () -> new ChunkPos(x, z).toString());
        category.addDetail("Generator", () -> String.valueOf(this.generator));
        return new ReportedException(report);
    }

    // ------------------------------------------------------------------
    // diagnostics
    // ------------------------------------------------------------------

    /**
     * Submits POPULATED demand for a single loaded chunk {@code (x, z)}
     * without waking its 8 neighbours (q-superchunk-port-0591). Used by
     * {@link #awaitPopulated} so waiting on one chunk's population does
     * not strip {@link #cascadeSuppressed} from surrounding dependency
     * frontier chunks and crawl outward across outer rings during save.
     */
    private void submitPopulateSingle(int x, int z) {
        long key = ChunkPos.asLong(x, z);
        Chunk chunk = this.loadedChunks.get(key);
        if (chunk == null) {
            return;
        }
        ItemHolder<Long, Chunk, ChunkSystem> holder = this.scheduling.holder(key);
        if (holder == null) {
            this.registeredChunks.put(key, chunk);
            holder = this.scheduling.adopt(key, ChunkStage.ACCESSIBLE, chunk);
        }
        if (holder.getStatus().ordinal() >= ChunkStage.POPULATED.ordinal()
                || holder.getTargetStatus().ordinal() >= ChunkStage.POPULATED.ordinal()) {
            return;
        }
        long ticketNs = System.nanoTime();
        if (this.populateTicketNanos.putIfAbsent(key, ticketNs) == null) {
            STAT_POP_FIRST_TICKET_NS.accumulateAndGet(ticketNs,
                    (cur, cand) -> cur == 0L ? cand : Math.min(cur, cand));
        }
        this.scheduling.demandPopulate(key);
        this.cascadeSuppressed.remove(key);
        demandPopulateDependencies(x, z);
    }

    /**
     * Save-side populated guard (q-superchunk-port-0357, census301 issue 1):
     * demands POPULATED for (x, z) and helps the scheduler from the calling
     * thread until the chunk reports terrain-populated or the deadline
     * passes. Returns true iff the chunk is populated on return. Bounded so
     * a stuck populate degrades to the pre-guard behaviour (save as-is)
     * instead of hanging the save path or losing the chunk.
     */
    public boolean awaitPopulated(int x, int z, long timeoutMs) {
        long key = ChunkPos.asLong(x, z);
        Chunk chunk = this.loadedChunks.get(key);
        if (chunk == null || chunk.isTerrainPopulated()) {
            return true;
        }
        submitPopulateSingle(x, z);
        long deadline = System.nanoTime() + Math.max(0L, timeoutMs) * 1_000_000L;
        while (true) {
            chunk = this.loadedChunks.get(key);
            if (chunk == null || chunk.isTerrainPopulated()) {
                return chunk == null || chunk.isTerrainPopulated();
            }
            ItemHolder<Long, Chunk, ChunkSystem> holder = this.scheduling.holder(key);
            if (holder != null && holder.getStatus().ordinal() >= ChunkStage.POPULATED.ordinal()) {
                return chunk.isTerrainPopulated();
            }
            if (System.nanoTime() >= deadline) {
                return chunk.isTerrainPopulated();
            }
            if (!helpOneTask()) {
                try {
                    Thread.sleep(1L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return chunk.isTerrainPopulated();
                }
            }
        }
    }

    /** True iff the spawn-grid chunk at {@code key} has completed POPULATED. */
    private boolean isSpawnGridChunkPopulated(long key) {
        Chunk chunk = this.loadedChunks.get(key);
        if (chunk == null) {
            chunk = this.registeredChunks.get(key);
        }
        if (chunk != null && chunk.isTerrainPopulated()) {
            return true;
        }
        ItemHolder<Long, Chunk, ChunkSystem> holder = this.scheduling.holder(key);
        return holder != null
                && holder.getStatus().ordinal() >= ChunkStage.POPULATED.ordinal();
    }

    /** Number of the 625 spawn-grid chunks that have completed POPULATED. */
    public int countSpawnGridPopulated(int spawnX, int spawnZ) {
        int populated = 0;
        for (int k = -192; k <= 192; k += 16) {
            for (int l = -192; l <= 192; l += 16) {
                long key = ChunkPos.asLong((spawnX + k) >> 4, (spawnZ + l) >> 4);
                if (isSpawnGridChunkPopulated(key)) {
                    populated++;
                }
            }
        }
        return populated;
    }

    /**
     * Spawn-grid POPULATED completion wait (q-superchunk-port-0713): helps
     * the scheduler from the calling (server) thread until every chunk of
     * the 25x25 spawn grid prewarmed by {@link #prewarmSpawnGrid} has
     * completed POPULATED, or the deadline passes. Called at the RETURN of
     * {@code MinecraftServer.initialWorldChunkLoad()} — i.e. before the
     * caller logs {@code Done} and before the first server tick — so grid
     * populate can no longer spill into post-Done ticking / shutdown drain
     * (q-0712: Done at populated=0, Time=25 vs 36 between runs, frontier
     * (13,23)/(14,23) grass-&gt;dirt diffs from random ticks on loaded
     * frontier chunks, total_s 75s -&gt; 97-103s). Bounded like
     * {@link #awaitPopulated}: on timeout it returns the populated count
     * reached and startup proceeds (degraded, never a hang).
     *
     * @return number of spawn-grid chunks populated on return (625 = all)
     */
    public int awaitSpawnGridPopulated(int spawnX, int spawnZ, long timeoutMs) {
        long startNs = System.nanoTime();
        long deadline = startNs + Math.max(0L, timeoutMs) * 1_000_000L;
        while (true) {
            int populated = countSpawnGridPopulated(spawnX, spawnZ);
            if (populated >= 625) {
                LOGGER.info("ChunkSystem spawn grid POPULATED complete before Done: "
                        + "populated={}/625 elapsedMs={}",
                        populated, (System.nanoTime() - startNs) / 1_000_000L);
                return populated;
            }
            if (System.nanoTime() >= deadline) {
                LOGGER.warn("ChunkSystem spawn grid POPULATED wait timed out before Done: "
                        + "populated={}/625 elapsedMs={} (startup proceeds degraded)",
                        populated, (System.nanoTime() - startNs) / 1_000_000L);
                return populated;
            }
            if (!helpOneTask()) {
                try {
                    Thread.sleep(1L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return countSpawnGridPopulated(spawnX, spawnZ);
                }
            }
        }
    }

    /**
     * Count of holders whose populate has been demanded (target status at
     * least POPULATED) but has not completed yet. This is the frontier set:
     * grid-edge populate cascades demand POPULATED for one ring of chunks
     * outside the 25x25 spawn grid, and those holders are not covered by
     * {@link #awaitSpawnGridPopulated}.
     */
    public int countDemandedPopulatePending() {
        int pending = 0;
        for (Long key : this.scheduling.scheduler().holderKeys()) {
            ItemHolder<Long, Chunk, ChunkSystem> holder = this.scheduling.scheduler().getHolder(key);
            if (holder != null
                    && holder.getTargetStatus().ordinal() >= ChunkStage.POPULATED.ordinal()
                    && holder.getStatus().ordinal() < ChunkStage.POPULATED.ordinal()) {
                pending++;
            }
        }
        return pending;
    }

    /**
     * Frontier POPULATED completion wait (q-superchunk-port-0714): helps the
     * scheduler from the calling (server) thread until every holder with an
     * outstanding POPULATED demand has completed, or the deadline passes.
     * q-0713 closed the spawn grid itself (625/625 before Done), but the
     * census still showed Class A diffs in exactly the 3 frontier chunks
     * whose populate only completed during the post-Done tick window
     * (diag populated=625, stopping populated=628): their decoration and
     * scheduled block updates landed after Done, while the vanilla
     * reference had settled them before Done, so random/scheduled tick
     * outcomes diverged (grass-&gt;dirt, water flow). Waiting for the
     * demanded frontier here moves that populate into the same pre-Done
     * phase as the grid. Bounded like {@link #awaitSpawnGridPopulated}:
     * on timeout, or when the pending count has not decreased for
     * {@code stallBreakMs}, it returns the pending count reached and
     * startup proceeds (degraded, never a hang).
     *
     * @return number of demanded-populate holders still pending on return
     *         (0 = all demanded populate completed)
     */
    public int awaitDemandedPopulated(long timeoutMs) {
        final long stallBreakMs = 15_000L;
        long startNs = System.nanoTime();
        long deadline = startNs + Math.max(0L, timeoutMs) * 1_000_000L;
        int lastPending = Integer.MAX_VALUE;
        long lastDecreaseNs = startNs;
        while (true) {
            int pending = countDemandedPopulatePending();
            long nowNs = System.nanoTime();
            if (pending < lastPending) {
                lastPending = pending;
                lastDecreaseNs = nowNs;
            }
            if (pending <= 0) {
                LOGGER.info("ChunkSystem demanded POPULATED complete before Done: "
                        + "pending=0 elapsedMs={}",
                        (nowNs - startNs) / 1_000_000L);
                return 0;
            }
            if (nowNs >= deadline || nowNs - lastDecreaseNs >= stallBreakMs * 1_000_000L) {
                LOGGER.warn("ChunkSystem demanded POPULATED wait ended before Done: "
                        + "pending={} elapsedMs={} (startup proceeds degraded)",
                        pending, (nowNs - startNs) / 1_000_000L);
                return pending;
            }
            if (!helpOneTask()) {
                try {
                    Thread.sleep(1L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return countDemandedPopulatePending();
                }
            }
        }
    }

    /**
     * Neighbourhood populated query for the strict save guard
     * (q-superchunk-port-0397, census301 Phase 1A unit D): true iff no
     * POPULATED cascade from (x, z) can still write into its 2x2 target
     * area. A chunk that is not loaded cannot run its cascade, so it
     * counts as populated here; a loaded chunk counts once it reports
     * terrain-populated or its holder has reached the POPULATED stage.
     */
    public boolean isPopulated(int x, int z) {
        long key = ChunkPos.asLong(x, z);
        Chunk chunk = this.loadedChunks.get(key);
        if (chunk == null || chunk.isTerrainPopulated()) {
            return true;
        }
        ItemHolder<Long, Chunk, ChunkSystem> holder = this.scheduling.holder(key);
        return holder != null
                && holder.getStatus().ordinal() >= ChunkStage.POPULATED.ordinal();
    }

    /**
     * Neighbour cascade-settlement query for the strict save guard's 3x3
     * neighbourhood check (q-superchunk-port-0591): true iff no pending
     * POPULATED cascade from neighbour {@code (x, z)} can still write into
     * an adjacent chunk. In addition to unloaded and already-populated
     * chunks ({@link #isPopulated}), a loaded dependency-frontier chunk
     * whose cascade is suppressed ({@link #cascadeSuppressed}) and which
     * carries no outstanding POPULATED demand ({@code targetStatus < POPULATED})
     * will not run a populate cascade and must not be provoked into
     * crawling outward during a save.
     */
    public boolean isNeighbourCascadeSettled(int x, int z) {
        if (isPopulated(x, z)) {
            return true;
        }
        long key = ChunkPos.asLong(x, z);
        if (!this.cascadeSuppressed.contains(key)) {
            return false;
        }
        ItemHolder<Long, Chunk, ChunkSystem> holder = this.scheduling.holder(key);
        return holder == null
                || holder.getTargetStatus().ordinal() < ChunkStage.POPULATED.ordinal();
    }

    public int pendingCount() {
        return this.scheduling.pendingCount();
    }

    /** Diagnostics (q-superchunk-port-0549): per-busy-holder snapshot lines behind {@link #pendingCount()}. */
    public java.util.List<String> busyHolderDescriptions() {
        return this.scheduling.busyHolderSnapshot();
    }

    public int holderCount() {
        return this.scheduling.holderCount();
    }

    public StatusAdvancingScheduler<Long, Chunk, ChunkSystem> scheduler() {
        return this.scheduling.scheduler();
    }
}
