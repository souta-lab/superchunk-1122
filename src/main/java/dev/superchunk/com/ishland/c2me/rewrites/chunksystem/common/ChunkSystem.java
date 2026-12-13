package dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.chunkio.AsyncAnvilIo;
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
import net.minecraft.world.gen.IChunkGenerator;
import net.minecraftforge.common.ForgeChunkManager;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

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

    // Run statistics, surfaced through /sc chunksystem.
    public static final AtomicLong STAT_DEMANDED = new AtomicLong();
    public static final AtomicLong STAT_FROM_DISK = new AtomicLong();
    public static final AtomicLong STAT_GENERATED = new AtomicLong();
    public static final AtomicLong STAT_REGISTERED = new AtomicLong();
    public static final AtomicLong STAT_POPULATE_RUNS = new AtomicLong();
    public static final AtomicLong STAT_FALLBACKS = new AtomicLong();
    public static final AtomicLong STAT_ABORTS = new AtomicLong();

    private final ChunkProviderServer provider;
    private final WorldServer world;
    private final IChunkGenerator generator;
    private final IChunkLoader chunkLoader;
    private final Long2ObjectMap<Chunk> loadedChunks;
    private final ReentrantLock genLock;
    private final int ringRadius;
    /** The server thread (captured at construction, which happens inside a server-thread provideChunk). */
    private final Thread ownerThread;
    /** Ticket placement, priority policy and reconcile: owned by the SchedulingManager. */
    private final SchedulingManager scheduling;
    /** Mirror of the provider's loaded set, safe to read from workers. */
    private final ConcurrentHashMap<Long, Chunk> registeredChunks = new ConcurrentHashMap<>();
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

    public ChunkSystem(ChunkProviderServer provider, WorldServer world, IChunkGenerator generator,
                       IChunkLoader chunkLoader, Long2ObjectMap<Chunk> loadedChunks,
                       ReentrantLock genLock, int workerThreads, int ringRadius) {
        this.provider = provider;
        this.world = world;
        this.generator = generator;
        this.chunkLoader = chunkLoader;
        this.loadedChunks = loadedChunks;
        this.genLock = genLock;
        this.ringRadius = Math.max(0, ringRadius);
        this.ownerThread = Thread.currentThread();
        this.scheduling = new SchedulingManager(this, workerThreads);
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
        // register, onLoad, cascade — inline, on this thread.
        Chunk dormant = ForgeChunkManager.fetchDormantChunk(key, this.world);
        if (dormant != null) {
            this.loadedChunks.put(key, dormant);
            this.registeredChunks.put(key, dormant);
            dormant.onLoad();
            this.scheduling.adopt(key, ChunkStage.ACCESSIBLE, dormant);
            dormant.populate(this.provider, this.generator);
            if (dormant.isTerrainPopulated()) {
                this.scheduling.adopt(key, ChunkStage.POPULATED, dormant);
            }
            submitRing(x, z);
            return dormant;
        }

        ItemTicket<Long, Chunk, ChunkSystem> ticket =
                this.scheduling.demand(key, ChunkStage.ACCESSIBLE);
        STAT_DEMANDED.incrementAndGet();
        long deadline = System.nanoTime() + DEMAND_WATCHDOG_NANOS;
        while (!ticket.future().isDone()) {
            if (!helpOneTask()) {
                LockSupport.parkNanos(100_000L);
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
            chunk = vanillaInlineProvide(x, z);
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
                this.scheduling.demandPopulate(key);
            }
        }
    }

    /** Submits BASE (materialisation) demand for the prefetch ring around a provided chunk. */
    private void submitRing(int x, int z) {
        if (this.ringRadius <= 0) {
            return;
        }
        for (int dx = -this.ringRadius; dx <= this.ringRadius; dx++) {
            for (int dz = -this.ringRadius; dz <= this.ringRadius; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) == 0) {
                    continue;
                }
                long key = ChunkPos.asLong(x + dx, z + dz);
                if (this.loadedChunks.containsKey(key)) {
                    continue;
                }
                this.scheduling.demandRing(key, Math.max(Math.abs(dx), Math.abs(dz)), this.ringRadius);
            }
        }
    }

    // ------------------------------------------------------------------
    // tick hooks (server thread)
    // ------------------------------------------------------------------

    /** Drains queued main-thread (ACCESSIBLE) steps. Called at provider tick head. */
    public void onTickStart() {
        this.scheduling.drainMain(MAIN_DRAIN_BUDGET);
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
                },
                BASE_CACHE_LIMIT,
                holder -> holder.getStatus() == ChunkStage.BASE);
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
        this.genLock.lock();
        try {
            Chunk registered = this.registeredChunks.get(key);
            if (registered != null) {
                holder.getItem().set(registered);
                return CompletableFuture.completedFuture(null);
            }
            Chunk chunk;
            try {
                chunk = this.generator.generateChunk(x, z);
            } catch (Throwable t) {
                // Mirrored from vanilla provideChunk; a demand waiter
                // rethrows this on the server thread, background ring
                // failures only fail their ticket.
                return CompletableFuture.failedFuture(generationCrash(t, x, z));
            }
            if (chunk == null) {
                return CompletableFuture.failedFuture(new IllegalStateException(
                        "Chunk generator returned null for (" + x + ", " + z + ")"));
            }
            holder.getItem().set(chunk);
            STAT_GENERATED.incrementAndGet();
            return CompletableFuture.completedFuture(null);
        } finally {
            this.genLock.unlock();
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
                // registered object (its onLoad already ran there).
                if (existing != chunk) {
                    holder.getItem().set(existing);
                }
                this.registeredChunks.put(key, existing);
                this.fromDisk.remove(key);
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
            chunk.onLoad();
            STAT_REGISTERED.incrementAndGet();
            // The neighbourhood may have just completed: this is the
            // cascade trigger point (see submitPopulateAround).
            submitPopulateAround(x, z);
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
        Chunk chunk = holder.getItem().get();
        if (chunk == null || this.registeredChunks.get(key) != chunk) {
            return CompletableFuture.failedFuture(
                    new StatusAbortException("chunk (" + x + ", " + z + ") unloaded before populate"));
        }
        this.genLock.lock();
        try {
            if (this.registeredChunks.get(key) != chunk) {
                return CompletableFuture.failedFuture(
                        new StatusAbortException("chunk (" + x + ", " + z + ") unloaded before populate"));
            }
            chunk.populate(this.provider, this.generator);
            STAT_POPULATE_RUNS.incrementAndGet();
            return CompletableFuture.completedFuture(null);
        } catch (Throwable t) {
            return CompletableFuture.failedFuture(t);
        } finally {
            this.genLock.unlock();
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
            this.genLock.lock();
            try {
                try {
                    chunk = this.generator.generateChunk(x, z);
                } catch (Throwable t) {
                    throw generationCrash(t, x, z);
                }
            } finally {
                this.genLock.unlock();
            }
        }
        if (chunk != null) {
            long key = ChunkPos.asLong(x, z);
            this.loadedChunks.put(key, chunk);
            this.registeredChunks.put(key, chunk);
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

    public int pendingCount() {
        return this.scheduling.pendingCount();
    }

    public int holderCount() {
        return this.scheduling.holderCount();
    }

    public StatusAdvancingScheduler<Long, Chunk, ChunkSystem> scheduler() {
        return this.scheduling.scheduler();
    }
}
