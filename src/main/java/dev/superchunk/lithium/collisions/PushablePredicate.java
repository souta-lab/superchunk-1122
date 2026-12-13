package dev.superchunk.lithium.collisions;

import com.google.common.base.Predicate;

import javax.annotation.Nullable;

/**
 * Marker wrapper standing in for upstream EntityPushablePredicate (Guava
 * Predicate form for 1.12.2). Extracted from
 * {@code EntitySelectorMixin} during integration (2026-12-13): nested types
 * of mixin classes cannot be loaded as regular classes at runtime
 * (NoClassDefFoundError in the stage-3 run B ticking-entity crash), so the
 * marker lives outside the mixin package.
 */
public class PushablePredicate<T> implements Predicate<T> {
    private final Predicate<T> first;
    private final Predicate<? super T> second;

    public PushablePredicate(Predicate<T> first, Predicate<? super T> second) {
        this.first = first;
        this.second = second;
    }

    @Override
    public boolean apply(@Nullable T t) {
        return this.first.apply(t) && this.second.apply(t);
    }
}
