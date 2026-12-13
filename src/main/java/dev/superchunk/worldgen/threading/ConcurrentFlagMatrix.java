/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/common/ConcurrentFlagMatrix.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.worldgen.threading;

import net.minecraft.world.gen.structure.WoodlandMansionPieces;

import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * 1.12.2 adaptation: upstream extends WoodlandMansionPieces.SimpleGrid (MansionGrid's grid
 * class) with a 3-arg (n, m, fallback) constructor; the 1.12.2 SimpleGrid constructor is
 * likewise (III)V and its methods are get/set/set/setIf/edgesTo (upstream setif). NOTE:
 * if SimpleGrid is package-private in 1.12.2 (as in MCP stable_39 sources), this subclass
 * will not compile from this package and the integrator must either widen access with an
 * access transformer or move the locking into the SimpleGrid mixin instead.
 */
public class ConcurrentFlagMatrix extends WoodlandMansionPieces.SimpleGrid {

    private final ReentrantReadWriteLock rwLock = new ReentrantReadWriteLock();

    public ConcurrentFlagMatrix(int n, int m, int fallback) {
        super(n, m, fallback);
    }

    @Override
    public void set(int i, int j, int value) {
        rwLock.writeLock().lock();
        try {
            super.set(i, j, value);
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    @Override
    public void set(int i0, int j0, int i1, int j1, int value) {
        rwLock.writeLock().lock();
        try {
            super.set(i0, j0, i1, j1, value);
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    @Override
    public int get(int i, int j) {
        rwLock.readLock().lock();
        try {
            return super.get(i, j);
        } finally {
            rwLock.readLock().unlock();
        }
    }

    @Override
    public void setIf(int i, int j, int expected, int newValue) {
        // semi-VanillaCopy
        if (this.get(i, j) == expected) {
            this.set(i, j, newValue);
        }
    }

    @Override
    public boolean edgesTo(int i, int j, int value) {
        rwLock.readLock().lock();
        try {
            return super.edgesTo(i, j, value);
        } finally {
            rwLock.readLock().unlock();
        }
    }
}
