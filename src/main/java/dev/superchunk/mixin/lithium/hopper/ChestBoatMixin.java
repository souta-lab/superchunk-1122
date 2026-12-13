// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
// NO 1.12.2 EQUIVALENT: ChestBoat does not exist in 1.12.2 (no chest boat; EntityBoat has no inventory, rideTick/EntityInLevelCallback movement tracking absent). File kept for completeness, must not be registered as a functional mixin.
package dev.superchunk.mixin.lithium.hopper;

import dev.superchunk.lithium.upstream.common.tracking.entity.ToggleableMovementTracker;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityMinecart;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Upstream targeted ChestBoat#rideTick (1.21 EntityVehicle). 1.12.2 has no ChestBoat
 * (EntityBoat gained a chest in 1.14-era; 1.12.2 boats are plain EntityBoat) and no
 * EntityInLevelCallback movement tracking, so the rideTick summarisation has no target.
 * Original logic preserved in comments below; mixin is NOT a functional 1.12.2 mixin.
 * TODO(verify): if boat-inventory hopper interaction is added, port to EntityBoat#onUpdate.
 */
// original (1.21):
// @Mixin(value = ChestBoat.class, priority = 2000)
// public abstract class ChestBoatMixin extends Entity {
//     @Intrinsic() @Override public void rideTick() { this.tickRidingSummarizeMovementNotifications(); }
//     private void tickRidingSummarizeMovementNotifications() {
//         EntityInLevelCallback changeListener = ((EntityAccessor) this).getChangeListener();
//         if (changeListener instanceof ToggleableMovementTracker t) {
//             Vec3 beforeTickPos = this.position();
//             int mask = t.lithium$setNotificationMask(0);
//             super.rideTick();
//             t.lithium$setNotificationMask(mask);
//             if (!beforeTickPos.equals(this.position())) changeListener.onMove();
//         } else super.rideTick();
//     }
// }
@Mixin(EntityMinecart.class)
public abstract class ChestBoatMixin extends Entity {

    protected ChestBoatMixin(net.minecraft.world.World world) {
        super(world);
    }

    @Shadow
    public abstract Vec3d getPositionVector();

    private void superchunk$tickRidingSummarizeMovementNotificationsPlaceholder(ToggleableMovementTracker tracker) {
        Vec3d beforeTickPos = this.getPositionVector();
        int beforeMovementNotificationMask = tracker.lithium$setNotificationMask(0);
        tracker.lithium$setNotificationMask(beforeMovementNotificationMask);
        if (!beforeTickPos.equals(this.getPositionVector())) {
            tracker.lithium$onMove();
        }
    }
}
