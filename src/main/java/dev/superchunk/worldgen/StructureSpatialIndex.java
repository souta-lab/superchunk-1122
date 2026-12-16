package dev.superchunk.worldgen;

import net.minecraft.util.math.ChunkPos;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Spatial bucket index over structure starts (populate candidate 2,
 * q-superchunk-port-0318).
 *
 * <p>Vanilla {@code MapGenStructure.generateStructure} scans every entry of
 * {@code structureMap} while holding the per-generator monitor, so populate
 * cost grows with the explored area and all workers serialize on it. This
 * index buckets each start by the coarse cells (16x16 chunks) its bounding
 * box overlaps. A chunk query only visits the single cell containing the
 * chunk: any start whose bounding box intersects that chunk necessarily
 * overlaps that cell, so the candidate set is exact (no starts are missed;
 * the caller still applies vanilla's precise intersection test).
 *
 * <p>Starts without a bounding box are kept in an always-queried fallback
 * list, mirroring vanilla's behaviour of visiting them on every call.
 * Membership is identity-based and add-only: {@code structureMap} entries
 * are never removed or replaced in vanilla flows (recursiveGenerate puts
 * only when absent; saved-data load puts once at initialization).
 */
public final class StructureSpatialIndex<T> {

    /** Cell edge length in chunks. */
    public static final int CELL_CHUNKS = 16;

    public static final AtomicLong STAT_FAST_PATH = new AtomicLong();
    public static final AtomicLong STAT_FALLBACK = new AtomicLong();
    public static final AtomicLong STAT_EMPTY = new AtomicLong();
    public static final AtomicLong STAT_INDEXED = new AtomicLong();

    private final ConcurrentHashMap<Long, CopyOnWriteArrayList<T>> buckets = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<T> noBox = new CopyOnWriteArrayList<>();
    private final Set<T> indexed = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Object addLock = new Object();

    static long cellKeyForChunk(int chunkX, int chunkZ) {
        int cellX = Math.floorDiv(chunkX, CELL_CHUNKS);
        int cellZ = Math.floorDiv(chunkZ, CELL_CHUNKS);
        return ChunkPos.asLong(cellX, cellZ);
    }

    /**
     * Adds {@code value} under every cell overlapped by the block-space box
     * [minX..maxX]x[minZ..maxZ]. Returns false if it was already indexed.
     */
    public boolean addIfAbsent(T value, int minX, int minZ, int maxX, int maxZ) {
        synchronized (this.addLock) {
            if (!this.indexed.add(value)) {
                return false;
            }
            int minCellX = Math.floorDiv(Math.floorDiv(minX, 16), CELL_CHUNKS);
            int minCellZ = Math.floorDiv(Math.floorDiv(minZ, 16), CELL_CHUNKS);
            int maxCellX = Math.floorDiv(Math.floorDiv(maxX, 16), CELL_CHUNKS);
            int maxCellZ = Math.floorDiv(Math.floorDiv(maxZ, 16), CELL_CHUNKS);
            for (int cx = minCellX; cx <= maxCellX; cx++) {
                for (int cz = minCellZ; cz <= maxCellZ; cz++) {
                    this.buckets.computeIfAbsent(ChunkPos.asLong(cx, cz),
                            k -> new CopyOnWriteArrayList<>()).add(value);
                }
            }
            STAT_INDEXED.incrementAndGet();
            return true;
        }
    }

    /** Adds a start that has no bounding box; it is returned for every query. */
    public boolean addNoBoxIfAbsent(T value) {
        synchronized (this.addLock) {
            if (!this.indexed.add(value)) {
                return false;
            }
            this.noBox.add(value);
            STAT_INDEXED.incrementAndGet();
            return true;
        }
    }

    /** Removes {@code value} from every cell overlapped by the given box (used when a start's box is rebuilt). */
    public void remove(T value, int minX, int minZ, int maxX, int maxZ) {
        synchronized (this.addLock) {
            if (!this.indexed.remove(value)) {
                return;
            }
            int minCellX = Math.floorDiv(Math.floorDiv(minX, 16), CELL_CHUNKS);
            int minCellZ = Math.floorDiv(Math.floorDiv(minZ, 16), CELL_CHUNKS);
            int maxCellX = Math.floorDiv(Math.floorDiv(maxX, 16), CELL_CHUNKS);
            int maxCellZ = Math.floorDiv(Math.floorDiv(maxZ, 16), CELL_CHUNKS);
            for (int cx = minCellX; cx <= maxCellX; cx++) {
                for (int cz = minCellZ; cz <= maxCellZ; cz++) {
                    List<T> bucket = this.buckets.get(ChunkPos.asLong(cx, cz));
                    if (bucket != null) {
                        bucket.remove(value);
                    }
                }
            }
            this.noBox.remove(value);
        }
    }

    public boolean isIndexed(T value) {
        synchronized (this.addLock) {
            return this.indexed.contains(value);
        }
    }

    public int indexedCount() {
        synchronized (this.addLock) {
            return this.indexed.size();
        }
    }

    /** Candidate starts for one chunk: its cell bucket plus the no-box list. */
    public List<T> candidatesForChunk(int chunkX, int chunkZ) {
        List<T> bucket = this.buckets.get(cellKeyForChunk(chunkX, chunkZ));
        if (bucket == null && this.noBox.isEmpty()) {
            return Collections.emptyList();
        }
        List<T> out = new ArrayList<>((bucket == null ? 0 : bucket.size()) + this.noBox.size());
        if (bucket != null) {
            out.addAll(bucket);
        }
        out.addAll(this.noBox);
        return out;
    }
}
