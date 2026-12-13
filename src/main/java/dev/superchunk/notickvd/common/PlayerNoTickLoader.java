package dev.superchunk.notickvd.common;

import dev.superchunk.notickvd.common.iterators.ChunkIterator;
import dev.superchunk.notickvd.common.iterators.SpiralIterator;
import it.unimi.dsi.fastutil.longs.Long2ReferenceLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ReferenceMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.ReferenceArrayList;
import dev.superchunk.SuperChunkMod;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.server.management.PlayerChunkMap;
import net.minecraftforge.common.ForgeChunkManager;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongFunction;

/**
 * 1.12.2 transcription of upstream {@code notickvd.common.PlayerNoTickLoader}.
 *
 * <p>The source-selection state machine (per-player spiral iterators, the
 * managed-chunk set, the in-flight cap driven by
 * {@code Config.maxConcurrentChunkLoads}, stuck-load sweeping) is transcribed
 * unchanged. The load mechanism is adapted:
 *
 * <ul>
 *   <li>Upstream added a ticket to C2ME's rewrites chunk system
 *       ({@code IChunkSystemAccess.addTicket(...)}) and awaited the
 *       SERVER_ACCESSIBLE status future, plus a vanilla
 *       {@code DistanceManager} ticket of type {@code c2me_notickvd} at
 *       level 33. 1.12.2 has neither the chunk system nor TicketType: loads
 *       are queued onto the server thread, {@code provideChunk(x, z)} runs
 *       there (the existing SuperChunk prefetch wiring inside
 *       ChunkProviderServer handles generation), and the returned chunk
 *       completes the future.</li>
 *   <li>Force-loading tickets (peripheral wiring pass): upstream's vanilla
 *       ticket kept DistanceManager from unloading no-tick chunks. The 1.12.2
 *       analogue is a ForgeChunkManager ticket lifecycle: a chunk is forced
 *       when its load completes ({@code loadChunk0}) and unforced when its
 *       ticket is removed ({@code removeTicket0}), after which the chunk is
 *       handed back to vanilla unloading. Tickets are requested lazily, one
 *       per {@code getMaxChunkListDepth()} forced chunks, and all released
 *       when the loader closes. If Forge's ticket budget is exhausted the
 *       load still proceeds unforced (the pre-wiring behaviour).</li>
 * </ul>
 */
public class PlayerNoTickLoader {

    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-NoTickVD");

    /** 1.12.2 has no flowsched ItemTicket.TicketType; name kept for parity. */
    public static final String TICKET_TYPE = "superchunk:notickvd";
    /** Placeholder for the upstream vanilla TicketType (see class Javadoc). */
    public static final String VANILLA_TICKET_TYPE = "superchunk_notickvd";

    private final PlayerChunkMap playerChunkMap;
    private final NoTickSystem noTickSystem;
    private final Long2ReferenceLinkedOpenHashMap<ChunkIterator> iterators = new Long2ReferenceLinkedOpenHashMap<>();
    private final LongSet managedChunks = new LongLinkedOpenHashSet();
    private final LongFunction<ChunkIterator> createFunction = pos -> new SpiralIterator(unpackX(pos), unpackZ(pos), this.viewDistance);
    private final ReferenceArrayList<CompletableFuture<Void>> chunkLoadFutures = new ReferenceArrayList<>();
    private final StuckLoadSweeper stuckLoads = new StuckLoadSweeper();
    private final AtomicBoolean closing = new AtomicBoolean(false);

    private int viewDistance = 12;
    private boolean dirtyManagedChunks = false;
    private boolean recreateIterators = false;
    private volatile long pendingLoadsCountSnapshot = 0L;
    private volatile int managedChunksCountSnapshot = 0;
    // q-superchunk-port-0277: immutable copy of managedChunks, refreshed on
    // the same cadence as the count snapshot, so the tick gates can query
    // membership from the server thread without touching the live set
    // (mutated on the scheduler thread). A refresh lag of one scheduler
    // tick is safe in both directions: a newly managed chunk ticks for a
    // few more ticks (performance only), and a released chunk either has
    // a player entry by then (the gates check entries first) or is no
    // longer in the block-tick iterable at all.
    private volatile LongSet managedChunksSnapshot = LongSets.EMPTY_SET;

    // ForgeChunkManager keep-alive state. Mutated only on the server thread
    // (every entry point below runs inside a scheduled task there).
    private final List<ForgeChunkManager.Ticket> forceTickets = new ArrayList<>();
    private final Map<Long, ForgeChunkManager.Ticket> forceTicketByChunk = new HashMap<>();
    private boolean forceTicketUnavailable = false;
    private boolean ticketsReleased = false;

    /** 1.12.2 ChunkPos has no static getX/getZ(long); unpack ChunkPos.asLong by hand. */
    private static int unpackX(long packed) {
        return (int) packed;
    }

    private static int unpackZ(long packed) {
        return (int) (packed >> 32);
    }

    public PlayerNoTickLoader(PlayerChunkMap playerChunkMap, NoTickSystem noTickSystem) {
        this.playerChunkMap = playerChunkMap;
        this.noTickSystem = noTickSystem;
    }

    public void addSource(ChunkPos chunkPos) {
        // fastutil 7.1 (the 1.12.2 version) Long2ReferenceMap has no
        // computeIfAbsent(long, LongFunction) overload; do get/put by hand.
        long key = ChunkPos.asLong(chunkPos.x, chunkPos.z);
        if (!this.iterators.containsKey(key)) {
            this.iterators.put(key, this.createFunction.apply(key));
        }
    }

    public void removeSource(ChunkPos chunkPos) {
        this.iterators.remove(ChunkPos.asLong(chunkPos.x, chunkPos.z));
        this.dirtyManagedChunks = true;
    }

    public void setViewDistance(int viewDistance) {
        this.viewDistance = viewDistance;
        this.recreateIterators = true;
    }

    public void tick() {
        if (this.closing.get()) {
            clearTickets();
            if (!this.ticketsReleased) {
                this.ticketsReleased = true;
                releaseAllForceTickets();
            }
            return;
        }

        if (this.recreateIterators) {
            this.dirtyManagedChunks = true;
            ObjectIterator<Long2ReferenceMap.Entry<ChunkIterator>> iterator = this.iterators.long2ReferenceEntrySet().fastIterator();
            while (iterator.hasNext()) {
                Long2ReferenceMap.Entry<ChunkIterator> entry = iterator.next();
                entry.setValue(this.createFunction.apply(entry.getLongKey()));
            }
            this.recreateIterators = false;
        }

        if (this.dirtyManagedChunks) {
            LongIterator chunkIterator = this.managedChunks.iterator();
            ObjectIterator<Long2ReferenceMap.Entry<ChunkIterator>> iteratorIterator = this.iterators.long2ReferenceEntrySet().fastIterator();
            while (chunkIterator.hasNext()) {
                long pos = chunkIterator.nextLong();
                int packedX = unpackX(pos);
                int packedZ = unpackZ(pos);

                boolean isUsed = false;
                // fastutil 7.1's fastIterator() is a plain ObjectIterator (not
                // bidirectional), so the upstream hasPrevious()/previous()
                // second pass is replaced by a fresh forward pass; the check
                // only ORs isInRange over all sources, so order is irrelevant.
                while (iteratorIterator.hasNext()) {
                    Long2ReferenceMap.Entry<ChunkIterator> entry = iteratorIterator.next();
                    isUsed |= entry.getValue().isInRange(packedX, packedZ);
                }

                if (!isUsed) {
                    this.removeTicket0(packedX, packedZ);
                    chunkIterator.remove();
                }
            }
            this.dirtyManagedChunks = false;
        }

        this.tickFutures();
    }

    private void clearTickets() {
        LongIterator iterator = this.managedChunks.iterator();
        while (iterator.hasNext()) {
            long pos = iterator.nextLong();

            this.removeTicket0(unpackX(pos), unpackZ(pos));

            iterator.remove();
        }
    }

    void tickFutures() {
        this.stuckLoads.sweep(this.playerChunkMap);
        this.chunkLoadFutures.removeIf(CompletableFuture::isDone);

        if (this.closing.get()) return;
        while (this.chunkLoadFutures.size() < Config.maxConcurrentChunkLoads && this.addOneTicket());

        {
            long pendingLoadsCount = 0L;
            ObjectIterator<Long2ReferenceMap.Entry<ChunkIterator>> iterator = this.iterators.long2ReferenceEntrySet().fastIterator();
            while (iterator.hasNext()) {
                Long2ReferenceMap.Entry<ChunkIterator> entry = iterator.next();
                pendingLoadsCount += entry.getValue().remaining();
            }
            this.pendingLoadsCountSnapshot = pendingLoadsCount;
        }

        this.managedChunksCountSnapshot = this.managedChunks.size();
        this.managedChunksSnapshot = this.managedChunks.isEmpty()
                ? LongSets.EMPTY_SET
                : LongSets.unmodifiable(new LongOpenHashSet(this.managedChunks));
    }

    /** Diagnostic gauge: size of the no-tick ring this loader holds. */
    public int getManagedChunksCount() {
        return this.managedChunksCountSnapshot;
    }

    /** q-superchunk-port-0277: snapshot membership query (any thread). */
    public boolean isManagedChunk(long pos) {
        return this.managedChunksSnapshot.contains(pos);
    }

    private boolean addOneTicket() {
        ObjectIterator<Long2ReferenceMap.Entry<ChunkIterator>> iteratorIterator = this.iterators.long2ReferenceEntrySet().fastIterator();
        while (iteratorIterator.hasNext()) {
            Long2ReferenceMap.Entry<ChunkIterator> entry = iteratorIterator.next();
            ChunkIterator iterator = entry.getValue();
            while (iterator.hasNext()) {
                ChunkPos pos = iterator.next();
                if (this.managedChunks.add(ChunkPos.asLong(pos.x, pos.z))) {
                    this.chunkLoadFutures.add(loadChunk(pos.x, pos.z));
                    this.iterators.getAndMoveToLast(entry.getLongKey());
                    return true;
                }
            }
        }

        return false;
    }

    private CompletableFuture<Void> loadChunk(int x, int z) {
        CompletableFuture<Void> future = this.stuckLoads.track(this.loadChunk0(x, z), new ChunkPos(x, z));
        future.thenRunAsync(() -> {
            try {
                this.chunkLoadFutures.remove(future);
                this.tickFutures();
            } catch (Throwable t) {
                LOGGER.error("Error while loading chunk [{}, {}]", x, z, t);
            }
        }, this.noTickSystem.executor);
        return future;
    }

    private CompletableFuture<Void> loadChunk0(int x, int z) {
        // 1.12.2 adaptation (see class Javadoc): upstream added a chunk-system
        // ticket and awaited SERVER_ACCESSIBLE; here the load is queued onto
        // the server thread and ChunkProviderServer.provideChunk completes it,
        // and the ForgeChunkManager ticket (upstream's vanilla DistanceManager
        // ticket at level 33) is requested for the loaded chunk.
        CompletableFuture<Void> future = new CompletableFuture<>();
        WorldServer world = this.playerChunkMap.getWorldServer();
        world.addScheduledTask(() -> {
            Chunk chunk;
            try {
                chunk = world.getChunkProvider().provideChunk(x, z);
            } catch (Throwable t) {
                future.completeExceptionally(t);
                return;
            }
            if (chunk != null) {
                this.forceLoad(x, z);
                future.complete(null);
            } else {
                future.completeExceptionally(new IllegalStateException(
                        "provideChunk returned null for [" + x + ", " + z + "]"));
            }
        });
        return future;
    }

    /** Server thread only: keep (x, z) loaded via a ForgeChunkManager ticket. */
    private void forceLoad(int x, int z) {
        long key = ChunkPos.asLong(x, z);
        if (this.forceTicketByChunk.containsKey(key)) {
            return;
        }
        ForgeChunkManager.Ticket ticket = null;
        for (ForgeChunkManager.Ticket candidate : this.forceTickets) {
            if (candidate.getChunkList().size() < candidate.getMaxChunkListDepth()) {
                ticket = candidate;
                break;
            }
        }
        if (ticket == null) {
            if (SuperChunkMod.INSTANCE == null) {
                return;
            }
            try {
                ticket = ForgeChunkManager.requestTicket(SuperChunkMod.INSTANCE,
                        this.playerChunkMap.getWorldServer(), ForgeChunkManager.Type.NORMAL);
            } catch (Throwable t) {
                ticket = null;
            }
            if (ticket == null) {
                if (!this.forceTicketUnavailable) {
                    this.forceTicketUnavailable = true;
                    LOGGER.warn("ForgeChunkManager ticket budget exhausted; no-tick chunks will not be force-kept");
                }
                return;
            }
            this.forceTickets.add(ticket);
        }
        ForgeChunkManager.forceChunk(ticket, new ChunkPos(x, z));
        this.forceTicketByChunk.put(key, ticket);
    }

    private void removeTicket0(int x, int z) {
        // Release the ForgeChunkManager force-load ticket for (x, z) on the
        // server thread (upstream removed both the chunk-system ticket and the
        // vanilla DistanceManager ticket), then hand the chunk back to vanilla
        // unloading unless a player entry is watching it.
        WorldServer world = this.playerChunkMap.getWorldServer();
        world.addScheduledTask(() -> {
            long key = ChunkPos.asLong(x, z);
            ForgeChunkManager.Ticket ticket = this.forceTicketByChunk.remove(key);
            if (ticket != null) {
                ForgeChunkManager.unforceChunk(ticket, new ChunkPos(x, z));
                if (ticket.getChunkList().isEmpty() && this.forceTickets.size() > 1) {
                    this.forceTickets.remove(ticket);
                    ForgeChunkManager.releaseTicket(ticket);
                }
            }
            if (this.playerChunkMap.getEntry(x, z) == null
                    && world.getChunkProvider() instanceof ChunkProviderServer) {
                Chunk chunk = ((ChunkProviderServer) world.getChunkProvider()).loadedChunks.get(key);
                if (chunk != null) {
                    ((ChunkProviderServer) world.getChunkProvider()).queueUnload(chunk);
                }
            }
        });
    }

    /** Server thread only (scheduled by the caller): release every ticket. */
    private void releaseAllForceTickets() {
        WorldServer world = this.playerChunkMap.getWorldServer();
        world.addScheduledTask(() -> {
            for (ForgeChunkManager.Ticket ticket : this.forceTickets) {
                try {
                    ForgeChunkManager.releaseTicket(ticket);
                } catch (Throwable ignored) {
                }
            }
            this.forceTickets.clear();
            this.forceTicketByChunk.clear();
        });
    }

    public long getPendingLoadsCount() {
        return this.pendingLoadsCountSnapshot;
    }

    public void close() {
        this.closing.set(true);
    }
}
