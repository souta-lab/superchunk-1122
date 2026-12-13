package dev.superchunk.lithium.upstream.common.tracking.entity;

public interface ToggleableMovementTracker {

    int lithium$setNotificationMask(int notificationMask);

    // q-0263: called by the 0245 hopper mixins when a tracked entity moves. Movement
    // tracking itself is DETACHED in 1.12.2 (no EntitySectionStorage), so the default
    // implementation is a no-op.
    default void lithium$onMove() {
    }
}
