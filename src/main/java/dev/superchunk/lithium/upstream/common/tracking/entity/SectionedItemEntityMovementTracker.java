// DETACHED (q-0246 adaptation): EntitySectionStorage-based tracking absent in 1.12.2. Original code preserved in git commit 101c1eb.
package dev.superchunk.lithium.upstream.common.tracking.entity;

public class SectionedItemEntityMovementTracker<S> {

    // q-0263 stub: the 0245 hopper mixin calls this on the (detached) tracker; tracking
    // itself stays inert in 1.12.2, matching the DETACHED state above.
    public void listenToEntityMovementOnce(SectionedEntityMovementListener listener) {
    }
}
