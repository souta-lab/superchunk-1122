package dev.superchunk.notickvd.common;

import dev.superchunk.notickvd.common.iterators.ChunkIterator;
import dev.superchunk.notickvd.common.iterators.SpiralIterator;
import it.unimi.dsi.fastutil.longs.Long2ReferenceLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ReferenceMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.ReferenceArrayList;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.server.management.PlayerChunkMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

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
 *   <li>TODO(1122): force-loading tickets. Upstream's vanilla ticket kept
 *       DistanceManager from unloading no-tick chunks. 1.12.2's analogue is
 *       a ForgeChunkManager ticket (or a PlayerChunkMap-side keep-alive);
 *       no such request is issued yet, so managed chunks rely on the
 *       surrounding vanilla player chunks / prefetch ring to stay loaded.
 *       Integration stage must add the ForgeChunkManager ticket lifecycle
 *       (request on addTicket, release on removeTicket0).</li>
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
    }

    /** Diagnostic gauge: size of the no-tick ring this loader holds. */
    public int getManagedChunksCount() {
        return this.managedChunksCountSnapshot;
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
        // the server thread and ChunkProviderServer.provideChunk completes it.
        // TODO(1122): also request a ForgeChunkManager force-load ticket for
        // (x, z) here (upstream's vanilla DistanceManager ticket at level 33).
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
                future.complete(null);
            } else {
                future.completeExceptionally(new IllegalStateException(
                        "provideChunk returned null for [" + x + ", " + z + "]"));
            }
        });
        return future;
    }

    private void removeTicket0(int x, int z) {
        // TODO(1122): release the ForgeChunkManager force-load ticket for
        // (x, z) on the server thread (upstream removed both the chunk-system
        // ticket and the vanilla DistanceManager ticket). No ticket is held
        // yet (see loadChunk0), so the removal is presently a no-op queued
        // for symmetry with the upstream main-thread handoff shape.
        WorldServer world = this.playerChunkMap.getWorldServer();
        world.addScheduledTask(() -> {
            // no-op until the ticket lifecycle lands (see TODO above)
        });
    }

    public long getPendingLoadsCount() {
        return this.pendingLoadsCountSnapshot;
    }

    public void close() {
        this.closing.set(true);
    }
}
