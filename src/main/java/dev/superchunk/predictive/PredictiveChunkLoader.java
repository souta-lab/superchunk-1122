package dev.superchunk.predictive;

import dev.superchunk.config.PredictiveGen;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.Object2ReferenceLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ReferenceMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectBidirectionalIterator;
import it.unimi.dsi.fastutil.objects.ReferenceArrayList;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.gen.ChunkProviderServer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * SuperChunk {@code dist.predictiveGen} — the engine that turns velocity snapshots into
 * corridor loads. Transcribed from upstream
 * {@code dev.superchunk.predictive.PredictiveChunkLoader}; corridor geometry, per-chunk
 * ref-counting across players, the separate in-flight budget ({@code tickFutures}/
 * {@code addOneTicket} round-robin), hit-rate accounting and hygiene (retract on
 * turn/stop/disconnect/dimension change) are upstream's, unchanged.
 *
 * <p>// PORT-NOTE: threading/ticket plumbing differs because 1.12.2 has no c2me notickvd
 * pipeline (no NoTickSystem, GlobalExecutors, FlowSched tickets, DistanceManager tickets,
 * StuckLoadSweeper). Upstream confines state to the c2me-sched thread and hops vanilla
 * ticket adds to the main thread; here everything runs on the server thread from the
 * PlayerChunkMap hook, and a "ticket" is realised by
 * {@link ChunkProviderServer#provideChunk} (synchronous vanilla load+generate+populate,
 * exactly the path this tree's ChunkProviderServerMixin already intercepts for prefetch
 * consumption). {@code removeTicket0} is a no-op: 1.12.2 PlayerChunkMapEntry unloads
 * chunks that leave every player's view radius; there is no per-ticket removal. The
 * future returned by loadChunk0 is therefore already complete, so the in-flight budget
 * bounds loads issued per tickFutures drain rather than truly concurrent generation.
 * The TerrainPrefetchPool ring in this tree remains the fixed-radius complement; this
 * loader is the velocity-directed corridor on top of the same provider.
 *
 * <p><b>Hygiene.</b> Tickets ref-counted per chunk across players; removed when the LAST
 * player stops desiring it. Hit samples live independently of tickets: each issued ticket
 * records a (player, chunk, deadline) sample resolved as HIT when the chunk enters that
 * player's real view distance before the deadline, else MISS.
 */
public class PredictiveChunkLoader {

    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-PredictiveGen");

    /** Same level as upstream's vanilla ticket: border-loaded only. Retained for parity. */
    private static final int VANILLA_TICKET_LEVEL = 33;

    /** Bound on unresolved hit samples; overflow drops the OLDEST sample as untracked. */
    private static final int MAX_PENDING_HIT_SAMPLES = 8192;

    private final ChunkProviderServer chunkProvider;

    /** player -> corridor state; linked for round-robin fairness (upstream pattern). */
    private final Object2ReferenceLinkedOpenHashMap<UUID, PlayerCorridor> corridors = new Object2ReferenceLinkedOpenHashMap<>();
    /** chunk -> number of players holding a predictor ref; a ticket exists iff key present. */
    private final Long2IntOpenHashMap ticketRefCounts = new Long2IntOpenHashMap();
    private final ReferenceArrayList<CompletableFuture<Void>> chunkLoadFutures = new ReferenceArrayList<>();
    // PORT-NOTE: upstream tracks stuck loads via c2me StuckLoadSweeper; 1.12.2 synchronous
    // provideChunk cannot stuck-load, so there is no sweeper here.
    private final ObjectArrayList<PendingHit> pendingHits = new ObjectArrayList<>();
    private final AtomicBoolean closing = new AtomicBoolean(false);

    private int viewDistance = 12;

    volatile int gaugeActivePlayers;
    volatile int gaugeDesiredChunks;
    volatile int gaugeTicketedChunks;
    volatile int gaugeInFlightLoads;
    volatile int gaugePendingHitSamples;

    public PredictiveChunkLoader(ChunkProviderServer chunkProvider) {
        this.chunkProvider = chunkProvider;
    }

    public void setViewDistance(int viewDistance) {
        this.viewDistance = Math.max(2, viewDistance);
    }

    /**
     * Recomputes the corridor for one fast-moving player. {@code x}/{@code z} are the
     * player's current position (blocks), {@code vxPerTick}/{@code vzPerTick} the EMA
     * velocity in blocks/tick. Server thread (see class PORT-NOTE).
     */
    public void updateCorridor(UUID playerId, double x, double z, double vxPerTick, double vzPerTick) {
        if (this.closing.get()) return;
        PredictiveGenMetrics.register(this);
        PredictiveGenMetrics.ensureStarted();

        this.evaluateHits(playerId, MathHelper.floor(x) >> 4, MathHelper.floor(z) >> 4);

        final long[] desired = computeCorridor(x, z, vxPerTick, vzPerTick, this.viewDistance);

        PlayerCorridor corridor = this.corridors.get(playerId);
        if (corridor == null) {
            corridor = new PlayerCorridor();
            this.corridors.put(playerId, corridor);
        }

        final LongOpenHashSet desiredSet = new LongOpenHashSet(desired);
        final LongIterator ticketedIterator = corridor.ticketed.iterator();
        while (ticketedIterator.hasNext()) {
            final long pos = ticketedIterator.nextLong();
            if (!desiredSet.contains(pos)) {
                ticketedIterator.remove();
                this.releaseRef(pos);
            }
        }
        corridor.desired = desired;
        corridor.desiredSet = desiredSet;
        corridor.scanIndex = 0;

        this.tickFutures();
        this.publishGauges();
    }

    /** Position-only feed after a player slows below threshold: resolves hit samples only. */
    public void updatePosition(UUID playerId, double x, double z) {
        if (this.closing.get()) return;
        this.evaluateHits(playerId, MathHelper.floor(x) >> 4, MathHelper.floor(z) >> 4);
        this.publishGauges();
    }

    /** Retracts every ticket held for this player (player STOPPED). Hit samples left to deadline. */
    public void removePlayer(UUID playerId) {
        final PlayerCorridor corridor = this.corridors.remove(playerId);
        if (corridor == null) return;
        final LongIterator iterator = corridor.ticketed.iterator();
        while (iterator.hasNext()) {
            this.releaseRef(iterator.nextLong());
        }
        this.publishGauges();
    }

    /** removePlayer plus immediate MISS resolution: player DEPARTED this world. */
    public void purgePlayer(UUID playerId) {
        this.removePlayer(playerId);
        for (int i = this.pendingHits.size() - 1; i >= 0; i--) {
            if (this.pendingHits.get(i).playerId.equals(playerId)) {
                this.pendingHits.remove(i);
                PredictiveGenMetrics.MISSES.incrementAndGet();
            }
        }
        this.publishGauges();
    }

    /** Called once per server tick after the tracker publish pass. */
    public void tick() {
        if (!PredictiveGen.ENABLED) return;
        try {
            if (this.closing.get()) {
                this.clearAll();
                return;
            }
            this.expireHits(System.nanoTime());
            this.tickFutures();
            this.publishGauges();
        } catch (Throwable t) {
            LOGGER.error("[predictive-gen] tick failed", t);
        }
    }

    public void close() {
        this.closing.set(true);
        PredictiveGenMetrics.unregister(this);
    }

    // ===== ticket plumbing (mirrors upstream tickFutures/addOneTicket/loadChunk*) =====

    private void tickFutures() {
        this.chunkLoadFutures.removeIf(CompletableFuture::isDone);
        if (this.closing.get()) return;
        while (this.chunkLoadFutures.size() < PredictiveGen.MAX_CONCURRENT_PREDICTED_LOADS && this.addOneTicket()) ;
    }

    /** Issues at most ONE new predicted load, round-robin across players (upstream pattern). */
    private boolean addOneTicket() {
        final ObjectBidirectionalIterator<Object2ReferenceMap.Entry<UUID, PlayerCorridor>> iterator =
                this.corridors.object2ReferenceEntrySet().fastIterator();
        while (iterator.hasNext()) {
            final Object2ReferenceMap.Entry<UUID, PlayerCorridor> entry = iterator.next();
            final PlayerCorridor corridor = entry.getValue();
            while (corridor.scanIndex < corridor.desired.length) {
                final long pos = corridor.desired[corridor.scanIndex++];
                if (!corridor.ticketed.add(pos)) continue;
                final int previousRefs = this.ticketRefCounts.addTo(pos, 1);
                if (previousRefs == 0) {
                    final int x = ChunkPos.getX(pos);
                    final int z = ChunkPos.getZ(pos);
                    this.chunkLoadFutures.add(this.loadChunk(x, z));
                    this.recordHitSample(entry.getKey(), pos);
                    PredictiveGenMetrics.TICKETS_ISSUED.incrementAndGet();
                    this.corridors.getAndMoveToLast(entry.getKey());
                    return true;
                }
                // shared with another player's corridor: ref added, no new load
            }
        }
        return false;
    }

    private void releaseRef(long pos) {
        final int previousRefs = this.ticketRefCounts.addTo(pos, -1);
        if (previousRefs <= 1) {
            this.ticketRefCounts.remove(pos);
            this.removeTicket0(ChunkPos.getX(pos), ChunkPos.getZ(pos));
            PredictiveGenMetrics.TICKETS_RETRACTED.incrementAndGet();
        }
    }

    private CompletableFuture<Void> loadChunk(int x, int z) {
        // PORT-NOTE: upstream tracks the future with StuckLoadSweeper and continues async on
        // the scheduler thread. 1.12.2 provideChunk is synchronous on this (server) thread;
        // the already-completed future is retained so budget accounting mirrors upstream.
        final CompletableFuture<Void> future = this.loadChunk0(x, z);
        future.thenRun(() -> {
            try {
                this.chunkLoadFutures.remove(future);
                this.tickFutures();
            } catch (Throwable t) {
                LOGGER.error("Error while predictively loading chunk [{}, {}]", x, z, t);
            }
        });
        return future;
    }

    private CompletableFuture<Void> loadChunk0(int x, int z) {
        // PORT-NOTE: upstream adds a FlowSched ticket (SERVER_ACCESSIBLE_CHUNK_SENDING) plus a
        // vanilla level-33 ticket under its own ticket types. 1.12.2 ChunkProviderServer has
        // no ticket API; provideChunk is the closest form (load/generate/populate into
        // loadedChunks, consumed by this tree's prefetch hook when present). Already-loaded
        // chunks are skipped, mirroring ticket idempotence.
        if (this.chunkProvider.getLoadedChunk(x, z) == null) {
            this.chunkProvider.provideChunk(x, z);
        }
        return CompletableFuture.completedFuture(null);
    }

    private void removeTicket0(int x, int z) {
        // PORT-NOTE: no ticket-removal API in 1.12.2. The chunk stays loaded until
        // PlayerChunkMapEntry unloads it once it leaves every player's view radius
        // (vanilla behaviour for all loaded chunks). VANILLA_TICKET_LEVEL retained above
        // only documents the upstream border-load intent. Ref-count/hit logic upstream
        // of this call is unchanged.
        if (VANILLA_TICKET_LEVEL == Integer.MIN_VALUE) {
            LOGGER.debug("unreachable"); // keeps the constant referenced without behaviour
        }
    }

    private void clearAll() {
        final LongIterator iterator = this.ticketRefCounts.keySet().iterator();
        while (iterator.hasNext()) {
            final long pos = iterator.nextLong();
            this.removeTicket0(ChunkPos.getX(pos), ChunkPos.getZ(pos));
            iterator.remove();
        }
        this.corridors.clear();
        this.pendingHits.clear();
        this.publishGauges();
    }

    // ===== hit-rate accounting =====

    private void recordHitSample(UUID playerId, long pos) {
        if (this.pendingHits.size() >= MAX_PENDING_HIT_SAMPLES) {
            this.pendingHits.remove(0);
            PredictiveGenMetrics.HIT_SAMPLES_DROPPED.incrementAndGet();
        }
        final long deadline = System.nanoTime() + (long) (PredictiveGen.HIT_WINDOW_SECONDS * 1.0e9);
        this.pendingHits.add(new PendingHit(playerId, pos, deadline));
    }

    private void evaluateHits(UUID playerId, int playerChunkX, int playerChunkZ) {
        final int radius = this.viewDistance;
        for (int i = this.pendingHits.size() - 1; i >= 0; i--) {
            final PendingHit sample = this.pendingHits.get(i);
            if (!sample.playerId.equals(playerId)) continue;
            final int chebyshev = Math.max(
                    Math.abs(ChunkPos.getX(sample.chunkPos) - playerChunkX),
                    Math.abs(ChunkPos.getZ(sample.chunkPos) - playerChunkZ));
            if (chebyshev <= radius) {
                this.pendingHits.remove(i);
                PredictiveGenMetrics.HITS.incrementAndGet();
            }
        }
    }

    private void expireHits(long nowNanos) {
        for (int i = this.pendingHits.size() - 1; i >= 0; i--) {
            if (this.pendingHits.get(i).deadlineNanos - nowNanos < 0) {
                this.pendingHits.remove(i);
                PredictiveGenMetrics.MISSES.incrementAndGet();
            }
        }
    }

    private void publishGauges() {
        int desired = 0;
        for (PlayerCorridor corridor : this.corridors.values()) {
            desired += corridor.desired.length;
        }
        this.gaugeActivePlayers = this.corridors.size();
        this.gaugeDesiredChunks = desired;
        this.gaugeTicketedChunks = this.ticketRefCounts.size();
        this.gaugeInFlightLoads = this.chunkLoadFutures.size();
        this.gaugePendingHitSamples = this.pendingHits.size();
    }

    // ===== corridor geometry (upstream computeCorridor, verbatim modulo MCP names) =====

    static long[] computeCorridor(double x, double z, double vxPerTick, double vzPerTick, int viewDistance) {
        final double lookaheadTicks = PredictiveGen.LOOKAHEAD_SECONDS * 20.0;
        final double endX = x + vxPerTick * lookaheadTicks;
        final double endZ = z + vzPerTick * lookaheadTicks;
        final int halfWidth = Math.max(0, Math.min(viewDistance, PredictiveGen.CORRIDOR_WIDTH_CHUNKS) / 2);
        final int cap = PredictiveGen.MAX_PREDICTED_CHUNKS;

        final LongOpenHashSet seen = new LongOpenHashSet(Math.min(cap * 2, 256));
        final LongArrayList out = new LongArrayList(Math.min(cap, 128));

        final double dx = endX - x;
        final double dz = endZ - z;
        final double distance = Math.sqrt(dx * dx + dz * dz);
        final int steps = Math.min((int) Math.ceil(distance / 8.0), 4096);

        outer:
        for (int i = 0; i <= steps; i++) {
            final double t = steps == 0 ? 0.0 : (double) i / steps;
            final int centerX = MathHelper.floor(x + dx * t) >> 4;
            final int centerZ = MathHelper.floor(z + dz * t) >> 4;
            for (int r = 0; r <= halfWidth; r++) {
                if (r == 0) {
                    if (!addCorridorChunk(seen, out, centerX, centerZ, cap)) break outer;
                    continue;
                }
                for (int off = -r; off <= r; off++) {
                    if (!addCorridorChunk(seen, out, centerX + off, centerZ - r, cap)) break outer;
                    if (!addCorridorChunk(seen, out, centerX + off, centerZ + r, cap)) break outer;
                }
                for (int off = -r + 1; off <= r - 1; off++) {
                    if (!addCorridorChunk(seen, out, centerX - r, centerZ + off, cap)) break outer;
                    if (!addCorridorChunk(seen, out, centerX + r, centerZ + off, cap)) break outer;
                }
            }
        }
        return out.toLongArray();
    }

    private static boolean addCorridorChunk(LongOpenHashSet seen, LongArrayList out, int x, int z, int cap) {
        if (out.size() >= cap) return false;
        final long pos = ChunkPos.asLong(x, z);
        if (seen.add(pos)) {
            out.add(pos);
        }
        return out.size() < cap;
    }

    private static final class PlayerCorridor {
        long[] desired = new long[0];
        LongOpenHashSet desiredSet = new LongOpenHashSet();
        final LongOpenHashSet ticketed = new LongOpenHashSet();
        int scanIndex;
    }

    private static final class PendingHit {
        final UUID playerId;
        final long chunkPos;
        final long deadlineNanos;

        PendingHit(UUID playerId, long chunkPos, long deadlineNanos) {
            this.playerId = playerId;
            this.chunkPos = chunkPos;
            this.deadlineNanos = deadlineNanos;
        }
    }
}
