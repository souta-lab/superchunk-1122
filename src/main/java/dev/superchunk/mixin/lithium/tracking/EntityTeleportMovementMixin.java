package dev.superchunk.mixin.lithium.tracking;

import dev.superchunk.lithium.tracking.entity.EntityMovementChangeLog;
import dev.superchunk.lithium.tracking.entity.EntityTrackingSupport;
import dev.superchunk.lithium.upstream.common.tracking.entity.MovementTrackerHelper;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * q-superchunk-port-0280: teleport seat for sectioned entity movement
 * tracking. {@code Entity#setLocationAndAngles} synchronizes
 * {@code lastTickPos*} with the new position before delegating to
 * {@code setPosition}, so the delta check in
 * {@link WorldEntityMovementMixin} cannot see an in-section teleport
 * (e.g. via {@code setPositionAndUpdate}). Comparing the arguments against
 * the current position at HEAD closes that hole; the bump targets the
 * entity's current membership section, and the destination section is
 * bumped by the chunk transfer / addEntity hooks when the entity lands.
 */
@Mixin(Entity.class)
public abstract class EntityTeleportMovementMixin {

    @Inject(method = "setLocationAndAngles", at = @At("HEAD"), require = 0)
    private void superchunk$trackTeleport(double x, double y, double z, float yaw, float pitch, CallbackInfo ci) {
        Entity self = (Entity) (Object) this;
        if (!self.addedToChunk || self.world == null || self.world.isRemote) {
            return;
        }
        if (x == self.posX && y == self.posY && z == self.posZ) {
            return;
        }
        int mask = MovementTrackerHelper.getNotificationMask(self);
        if (mask == 0 || !EntityTrackingSupport.isActive()) {
            return;
        }
        EntityMovementChangeLog.recordMovementAt(self.world, self.chunkCoordX, self.chunkCoordY, self.chunkCoordZ,
                mask, self.world.getTotalWorldTime());
    }
}
