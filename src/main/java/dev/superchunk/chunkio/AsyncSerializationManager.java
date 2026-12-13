package dev.superchunk.chunkio;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.ChunkPos;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The asynchronous chunk-serialization write pipeline (upstream
 * C2ME {@code AsyncSerializationManager}, adapted to 1.12.2's Anvil
 * save path).
 *
 * <p>Upstream, pending chunk NBT does not trickle out one entry per
 * call on a single file-IO thread: a serialization manager claims the
 * pending set, stripes it by region file and writes the stripes in
 * parallel, joining before the caller proceeds. The first port put
 * that whole pipeline inside {@code AnvilChunkLoaderMixin}; this class
 * is the pipeline as a unit of its own, and the mixin is now only the
 * hook that delegates to it:
 *
 * <ol>
 *   <li><b>Claim:</b> every pending entry whose position is not
 *       already being saved is claimed up front (mirroring vanilla's
 *       {@code chunksBeingSaved} bookkeeping, so duplicate suppression
 *       in {@code addChunkToPending} keeps working) and removed from
 *       the pending map.</li>
 *   <li><b>Stripe:</b> writes are keyed by
 *       {@link #regionStripe(File, ChunkPos)} — one stripe per region
 *       file — so writes into the same {@code RegionFile} stay
 *       strictly serial (it is not thread-safe) while different
 *       region files proceed concurrently on {@link AsyncAnvilIo}.</li>
 *   <li><b>Join:</b> the caller blocks in {@code awaitStripes} until
 *       the drain is on disk, preserving {@code writeNextIO}'s
 *       synchronous contract (and therefore {@code flush()}'s
 *       termination condition).</li>
 * </ol>
 *
 * <p>The NBT snapshots themselves are produced by the caller before
 * this pipeline sees them: {@code Chunk -> NBTTagCompound}
 * ({@code writeChunkToNBT}) reads live chunk state and must stay on
 * the owning thread — moving it off-thread would race chunk mutation.
 * The byte encoding inside each stripe write is
 * {@link DirectChunkNbtEncoder}'s. Per-chunk failures are logged and
 * swallowed, exactly as vanilla's drain does.
 */
public final class AsyncSerializationManager {

    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-ChunkIO");

    /** One region-file write of an already-serialised chunk snapshot. */
    @FunctionalInterface
    public interface ChunkWriter {
        void write(ChunkPos pos, NBTTagCompound compound) throws IOException;
    }

    private static final AtomicLong WRITES_COMPLETED = new AtomicLong();
    private static final AtomicLong WRITES_FAILED = new AtomicLong();
    private static final AtomicLong DRAINS = new AtomicLong();

    private AsyncSerializationManager() {
    }

    /** Stripe key: one stripe per region file within the given save directory. */
    public static long regionStripe(File saveLocation, ChunkPos pos) {
        long regionX = pos.x >> 5;
        long regionZ = pos.z >> 5;
        long dirHash = saveLocation.getAbsolutePath().hashCode() & 0xffffffffL;
        return (dirHash << 32) | ((regionX & 0xffffL) << 16) | (regionZ & 0xffffL);
    }

    /**
     * Claims and writes every claimable pending save, blocking until
     * the drain is on disk.
     *
     * @param chunksToSave    the loader's pending map (claimed entries are removed)
     * @param chunksBeingSaved the loader's being-saved set (claimed positions are
     *                         added for the duration of their write)
     * @param saveLocation    the loader's chunk save directory (stripe key input)
     * @param writer          performs one chunk's region-file write
     * @return {@code true} if pending work remains after this drain
     *         (including the case where everything pending was already
     *         being saved elsewhere and nothing could be claimed)
     */
    public static boolean drainPendingSaves(Map<ChunkPos, NBTTagCompound> chunksToSave,
                                            Set<ChunkPos> chunksBeingSaved,
                                            File saveLocation,
                                            ChunkWriter writer) {
        List<Map.Entry<ChunkPos, NBTTagCompound>> batch = new ArrayList<>();
        for (Map.Entry<ChunkPos, NBTTagCompound> entry : chunksToSave.entrySet()) {
            if (chunksBeingSaved.add(entry.getKey())) {
                batch.add(entry);
            }
        }
        if (batch.isEmpty()) {
            return true; // everything pending is already being saved elsewhere
        }
        for (Map.Entry<ChunkPos, NBTTagCompound> entry : batch) {
            chunksToSave.remove(entry.getKey(), entry.getValue());
        }

        AsyncAnvilIo io = AsyncAnvilIo.get();
        List<Long> stripes = new ArrayList<>(batch.size());
        for (Map.Entry<ChunkPos, NBTTagCompound> entry : batch) {
            ChunkPos pos = entry.getKey();
            NBTTagCompound compound = entry.getValue();
            long stripe = regionStripe(saveLocation, pos);
            stripes.add(stripe);
            io.submitStriped(stripe, () -> {
                try {
                    writer.write(pos, compound);
                    WRITES_COMPLETED.incrementAndGet();
                } catch (Exception e) {
                    WRITES_FAILED.incrementAndGet();
                    LOGGER.error("Failed to save chunk", e);
                } finally {
                    chunksBeingSaved.remove(pos);
                }
            });
        }
        // writeNextIO's contract is synchronous: block until this drain is on disk.
        io.awaitStripes(stripes);
        DRAINS.incrementAndGet();
        return !chunksToSave.isEmpty();
    }

    public static long writesCompleted() {
        return WRITES_COMPLETED.get();
    }

    public static long writesFailed() {
        return WRITES_FAILED.get();
    }

    public static long drains() {
        return DRAINS.get();
    }
}
