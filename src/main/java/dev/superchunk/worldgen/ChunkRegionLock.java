package dev.superchunk.worldgen;

import java.util.Arrays;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Spatial per-chunk 3x3 striped region lock for parallel chunk populate.
 * Uses a 32x32 (1024-stripe) toroidal lock grid indexed by chunk coordinates.
 * Any two chunks >= 3 chunks apart (e.g. same 4x4 graph-coloring phase) lock
 * completely disjoint stripes and run 100% concurrently across all CPU cores.
 * Stripes are always acquired in strictly ascending index order (deadlock-free).
 */
public final class ChunkRegionLock {

    private static final int MASK = 31;
    private static final int STRIPES = 32 * 32;
    private final ReentrantLock[] locks = new ReentrantLock[STRIPES];

    public ChunkRegionLock() {
        for (int i = 0; i < STRIPES; i++) {
            this.locks[i] = new ReentrantLock();
        }
    }

    private static int stripeIndex(int cx, int cz) {
        return ((cx & MASK) << 5) | (cz & MASK);
    }

    /** Computes the 9 sorted stripe indices for the 3x3 neighbourhood around (x, z). */
    public int[] stripesFor(int x, int z) {
        int[] raw = new int[9];
        int k = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                raw[k++] = stripeIndex(x + dx, z + dz);
            }
        }
        Arrays.sort(raw);
        return raw;
    }

    public int[] lockRegion(int x, int z) {
        int[] stripes = stripesFor(x, z);
        for (int idx : stripes) {
            this.locks[idx].lock();
        }
        return stripes;
    }

    public int[] tryLockRegion(int x, int z) {
        int[] stripes = stripesFor(x, z);
        for (int i = 0; i < stripes.length; i++) {
            if (!this.locks[stripes[i]].tryLock()) {
                for (int j = i - 1; j >= 0; j--) {
                    this.locks[stripes[j]].unlock();
                }
                return null;
            }
        }
        return stripes;
    }

    public void unlockRegion(int[] stripes) {
        for (int i = stripes.length - 1; i >= 0; i--) {
            this.locks[stripes[i]].unlock();
        }
    }

    public boolean isHeldByCurrentThread() {
        for (ReentrantLock lock : this.locks) {
            if (lock.isHeldByCurrentThread()) {
                return true;
            }
        }
        return false;
    }
}
