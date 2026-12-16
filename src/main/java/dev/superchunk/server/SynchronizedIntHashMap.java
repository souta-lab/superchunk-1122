package dev.superchunk.server;

import net.minecraft.util.IntHashMap;

/**
 * An {@link IntHashMap} whose public operations are serialized on the
 * instance monitor (q-superchunk-port-0326/0327, IntHashMap secondary seat).
 *
 * <p>Vanilla {@code IntHashMap} is a plain array + linked-list structure with
 * rehashing and has no synchronization. {@code EntityTracker} touches its
 * {@code trackedEntityHashTable} from {@code track} / {@code untrack} /
 * {@code getEntry} call sites; SuperChunk's parallel populate workers reach
 * {@code track} via {@code WorldEntitySpawner} while the server thread is
 * ticking, so unsynchronized mutation can corrupt the bucket array or entry
 * links (lost entries, wrong lookups). Serializing every public operation on
 * one monitor closes the structural-corruption window. Internal self-calls
 * (e.g. {@code addKey} consulting the table while growing) re-enter the same
 * monitor, which is safe because Java monitors are reentrant.
 *
 * <p>Compound check-then-act sequences spanning multiple calls are not made
 * atomic by this class; the observed duplicate-track crash was fully
 * explained by the non-atomic entity id counter and is fixed separately by
 * {@code EntityIdAtomicMixin}. This class addresses only the structural
 * integrity of the table itself.
 */
public class SynchronizedIntHashMap<V> extends IntHashMap<V> {

    @Override
    public synchronized V lookup(int key) {
        return super.lookup(key);
    }

    @Override
    public synchronized boolean containsItem(int key) {
        return super.containsItem(key);
    }

    @Override
    public synchronized void addKey(int key, V value) {
        super.addKey(key, value);
    }

    @Override
    public synchronized V removeObject(int key) {
        return super.removeObject(key);
    }

    @Override
    public synchronized void clearMap() {
        super.clearMap();
    }
}
