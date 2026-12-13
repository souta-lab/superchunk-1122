// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
// NO 1.12.2 EQUIVALENT: Entity has no levelCallback/EntityInLevelCallback in 1.12.2 (setPos-based movement only, no section tracking).
package dev.superchunk.mixin.lithium.hopper;

/**
 * 1.21: @Accessor("levelCallback") EntityInLevelCallback getChangeListener() on Entity.
 * 1.12.2 Entity has no levelCallback / EntityInLevelCallback (no EntitySection movement
 * tracking). NO EQUIVALENT field; accessor kept as Object placeholder with TODO(verify) so
 * call sites (AbstractMinecartMixin, EntityDataAccessorMixin) retain upstream shape.
 * TODO(verify): tracking category must supply the 1.12.2 movement-listener field or drop these.
 *
 * q-0263: this is deliberately NOT a @Mixin interface. It was never registered in
 * mixins.superchunk.json, an @Accessor for the nonexistent field fails AP validation,
 * and a default method is not allowed in an interface mixin targeting a class.
 * It stays a plain interface so the call sites keep their upstream shape.
 */
public interface EntityAccessor {

    // q-0263: there is no field to access in 1.12.2, so this is a plain default
    // method instead of an @Accessor (the AP rejected the nonexistent target).
    // It always returns null: no entity has a movement listener in 1.12.2, so the
    // ToggleableMovementTracker branches at the call sites never engage, matching
    // the DETACHED state of the movement-tracking category.
    default Object getChangeListener() {
        return null;
    }
}
