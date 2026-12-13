// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
// NO 1.12.2 EQUIVALENT: net.minecraft.server.commands.data.EntityDataAccessor does not exist in 1.12.2.
package dev.superchunk.mixin.lithium.hopper;

import dev.superchunk.lithium.hopper.EntityAccessor;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.nbt.NBTTagCompound;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 1.21 targeted server EntityDataAccessor#setData (the /data command accessor), notifying the
 * entity movement tracker after a UUID rewrite so hoppers re-check item entities.
 * 1.12.2: no EntityDataAccessor class (data command machinery differs; EntityDataManager exists
 * but has no setData(UUID) path). NO EQUIVALENT target; logic kept below.
 * TODO(verify): injection point - closest 1.12.2 surface is Entity#readFromNBT / setUUID.
 */
// original (1.21):
// @Mixin(EntityDataAccessor.class)
// public class EntityDataAccessorMixin {
//     @Shadow @Final private Entity entity;
//     @Inject(method = "setData", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;setUUID(Ljava/util/UUID;)V", shift = At.Shift.AFTER))
//     private void updateEntityTrackerEngine(CompoundTag nbt, CallbackInfo ci) {
//         if (this.entity instanceof ItemEntity) ((EntityAccessor) this.entity).getChangeListener().onMove();
//     }
// }
@Mixin(EntityItem.class)
public abstract class EntityDataAccessorMixin {

    @Shadow
    protected abstract void setUUID(java.util.UUID uuid); // TODO(verify): Entity#setUUID exists in 1.12.2 with this name

    @Inject(method = "readFromNBT", at = @At("TAIL"), require = 0)
    private void superchunk$updateEntityTrackerEngine(NBTTagCompound nbt, CallbackInfo ci) {
        Entity entity = (Entity) (Object) this;
        if (entity instanceof EntityItem) {
            Object changeListener = ((EntityAccessor) entity).getChangeListener();
            if (changeListener instanceof dev.superchunk.lithium.upstream.common.tracking.entity.ToggleableMovementTracker) { dev.superchunk.lithium.upstream.common.tracking.entity.ToggleableMovementTracker tracker = (dev.superchunk.lithium.upstream.common.tracking.entity.ToggleableMovementTracker) changeListener;
                tracker.lithium$onMove();
            }
            // TODO(verify): upstream called changeListener.onMove() via EntityInLevelCallback.
        }
    }
}
