package dev.superchunk.server;

import net.minecraft.util.IntHashMap;

/**
 * Thread-safe {@link IntHashMap}: every mutating and reading operation is
 * synchronized on the map instance itself.
 *
 * <p>Vanilla {@code IntHashMap} is a plain open-addressing table: concurrent
 * {@code addKey} / {@code removeObject} calls can interleave inside
 * {@code grow()} and corrupt the slot array or lose entries. Under
 * SuperChunk's parallel populate, {@code EntityTracker.track()} and
 * {@code EntityTracker.untrack()} run on ChunkSystem worker threads while the
 * server thread also tracks/untracks entities, so the tracker's
 * {@code trackedEntityHashTable} must be safe for concurrent use. Synchronizing
 * the map's own methods protects every access path (vanilla internals included),
 * not just the entry points a mixin could wrap.
 */
public class SynchronizedIntHashMap<T> extends IntHashMap<T> {

    @Override
    public synchronized T lookup(int key) {
        return super.lookup(key);
    }

    @Override
    public synchronized boolean containsItem(int key) {
        return super.containsItem(key);
    }

    @Override
    public synchronized void addKey(int key, T value) {
        super.addKey(key, value);
    }

    @Override
    public synchronized T removeObject(int key) {
        return super.removeObject(key);
    }

    @Override
    public synchronized void clearMap() {
        super.clearMap();
    }
}
