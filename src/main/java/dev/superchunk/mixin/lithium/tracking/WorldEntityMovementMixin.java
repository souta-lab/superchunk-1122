package dev.superchunk.mixin.lithium.tracking;

import dev.superchunk.lithium.tracking.entity.EntityMovementChangeLog;
import dev.superchunk.lithium.tracking.entity.EntityTrackingSupport;
import dev.superchunk.lithium.upstream.common.tracking.entity.MovementTrackerHelper;
import net.minecraft.entity.Entity;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * q-superchunk-port-0280: in-section motion seat for sectioned entity
 * movement tracking.
 *
 * <p>1.12.2 entities do not funnel position changes through one setter:
 * {@code Entity#move} offsets the bounding box and writes the position
 * fields directly before calling back into the world. The one point every
 * real position change passes is the HEAD of
 * {@code World#updateEntityWithOptionalForce}, where
 * {@code lastTickPos*} still holds the position at the start of the
 * entity's current tick pass (the method body overwrites it first thing;
 * nested calls from {@code Entity#move} / {@code Entity#setPosition}
 * during the pass therefore still see the tick-start position and detect
 * the delta, while the outer per-tick call sees pos == lastTickPos and
 * stays silent). A nonzero delta bumps the entity's current membership
 * section. Detection is a superset of real section changes (motion inside
 * one section also bumps it), which is the safe direction: it can only
 * cost a scan, never lose one.
 */
@Mixin(World.class)
public abstract class WorldEntityMovementMixin {

    @Inject(method = "updateEntityWithOptionalForce", at = @At("HEAD"), require = 0)
    private void superchunk$trackEntityMovement(Entity entity, boolean forceUpdate, CallbackInfo ci) {
        World self = (World) (Object) this;
        if (self.isRemote || !entity.addedToChunk) {
            return;
        }
        if (entity.posX == entity.lastTickPosX && entity.posY == entity.lastTickPosY && entity.posZ == entity.lastTickPosZ) {
            return;
        }
        int mask = MovementTrackerHelper.getNotificationMask(entity);
        if (mask == 0 || !EntityTrackingSupport.isActive()) {
            return;
        }
        EntityMovementChangeLog.recordMovementAt(self, entity.chunkCoordX, entity.chunkCoordY, entity.chunkCoordZ,
                mask, self.getTotalWorldTime());
    }
}
