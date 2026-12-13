package dev.superchunk.lithium.tracking.entity;

import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * q-superchunk-port-0280: canonical registry for
 * {@link SectionedEntityMovementTracker}s (upstream: LithiumData's
 * reference-counted per-world tracker sets) plus the armed one-shot
 * listener dispatch fed by {@link EntityMovementChangeLog}.
 *
 * <p>Canonicalization matters because every hopper owns up to three
 * trackers and neighbouring hoppers routinely share a (class, range) pair;
 * upstream shares one instance per pair and reference-counts it. The armed
 * set holds only trackers with pending one-shot listeners (sleeping
 * hoppers), so the per-movement dispatch iterates a usually-empty set.
 */
public final class EntityMovementTrackers {

    private static final WeakHashMap<World, Map<Key, SectionedEntityMovementTracker<?>>> CANONICAL = new WeakHashMap<>();
    private static final WeakHashMap<World, Set<SectionedEntityMovementTracker<?>>> ARMED = new WeakHashMap<>();

    private EntityMovementTrackers() {
    }

    private static final class Key {
        private final Class<?> trackerType;
        private final Class<?> clazz;
        private final int[] range;

        Key(SectionedEntityMovementTracker<?> tracker) {
            this.trackerType = tracker.getClass();
            this.clazz = tracker.trackedClass();
            this.range = tracker.rangeKey();
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof Key other)) {
                return false;
            }
            return this.trackerType == other.trackerType && this.clazz == other.clazz
                    && Arrays.equals(this.range, other.range);
        }

        @Override
        public int hashCode() {
            int h = this.trackerType.hashCode() * 31 + this.clazz.hashCode();
            return h * 31 + Arrays.hashCode(this.range);
        }
    }

    /**
     * Returns the canonical instance for {@code candidate}'s key (registering
     * the candidate itself when it is the first), with the reference count
     * incremented. Callers must pair every obtained tracker with
     * {@code unRegister()}.
     */
    @SuppressWarnings("unchecked")
    public static synchronized <T extends SectionedEntityMovementTracker<?>> T registerCanonical(T candidate) {
        Map<Key, SectionedEntityMovementTracker<?>> map =
                CANONICAL.computeIfAbsent(candidate.world(), w -> new HashMap<>());
        Key key = new Key(candidate);
        SectionedEntityMovementTracker<?> existing = map.get(key);
        if (existing != null) {
            existing.register();
            return (T) existing;
        }
        map.put(key, candidate);
        candidate.register();
        return candidate;
    }

    static synchronized void removeCanonical(SectionedEntityMovementTracker<?> tracker) {
        Map<Key, SectionedEntityMovementTracker<?>> map = CANONICAL.get(tracker.world());
        if (map != null) {
            map.remove(new Key(tracker), tracker);
        }
    }

    static synchronized void arm(SectionedEntityMovementTracker<?> tracker) {
        ARMED.computeIfAbsent(tracker.world(), w -> new HashSet<>()).add(tracker);
    }

    static synchronized void disarm(SectionedEntityMovementTracker<?> tracker) {
        Set<SectionedEntityMovementTracker<?>> set = ARMED.get(tracker.world());
        if (set != null) {
            set.remove(tracker);
        }
    }

    /** Dispatch from the change log: wakes armed trackers covering the bumped section. */
    static void onMovement(World world, int chunkX, int sliceY, int chunkZ, int mask, long time) {
        List<SectionedEntityMovementTracker<?>> snapshot;
        synchronized (EntityMovementTrackers.class) {
            Set<SectionedEntityMovementTracker<?>> set = ARMED.get(world);
            if (set == null || set.isEmpty()) {
                return;
            }
            snapshot = new ArrayList<>(set);
        }
        for (SectionedEntityMovementTracker<?> tracker : snapshot) {
            if (tracker.acceptsSection(chunkX, sliceY, chunkZ, mask)) {
                tracker.handleMovement(time);
            }
        }
    }
}
