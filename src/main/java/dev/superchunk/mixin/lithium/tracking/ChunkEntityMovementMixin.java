package dev.superchunk.mixin.lithium.tracking;

import dev.superchunk.lithium.tracking.entity.EntityMovementChangeLog;
import dev.superchunk.lithium.tracking.entity.EntityTrackingSupport;
import net.minecraft.entity.Entity;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * q-superchunk-port-0280: membership seat for sectioned entity movement
 * tracking. Upstream Lithium learned about entity movement from its
 * EntitySection storage; 1.12.2's membership structure is
 * {@code Chunk.entityLists}, whose only mutation points are
 * {@code Chunk#addEntity} (spawn, chunk transfer target, chunk load) and
 * {@code Chunk#removeEntityAtIndex} (despawn, chunk transfer source,
 * unload). Bumping at both makes every appearance/disappearance of a
 * tracked entity visible to {@link EntityMovementChangeLog}; in-section
 * motion is covered by {@link WorldEntityMovementMixin} and teleports by
 * {@link EntityTeleportMovementMixin}.
 */
@Mixin(Chunk.class)
public abstract class ChunkEntityMovementMixin {

    @Inject(method = "addEntity", at = @At("RETURN"), require = 0)
    private void superchunk$trackEntityAdded(Entity entity, CallbackInfo ci) {
        World world = ((Chunk) (Object) this).getWorld();
        if (world != null && !world.isRemote && EntityTrackingSupport.isActive()) {
            // chunkCoordX/Y/Z are already set by addEntity at RETURN.
            EntityMovementChangeLog.recordMovement(world, entity);
        }
    }

    @Inject(method = "removeEntityAtIndex", at = @At("HEAD"), require = 0)
    private void superchunk$trackEntityRemoved(Entity entity, int index, CallbackInfo ci) {
        World world = ((Chunk) (Object) this).getWorld();
        if (world != null && !world.isRemote && EntityTrackingSupport.isActive()) {
            // HEAD: the entity's chunkCoordX/Y/Z still name this section.
            EntityMovementChangeLog.recordMovement(world, entity);
        }
    }

    @Inject(method = "onUnload", at = @At("HEAD"), require = 0)
    private void superchunk$dropChunkMovementTimes(CallbackInfo ci) {
        Chunk self = (Chunk) (Object) this;
        World world = self.getWorld();
        if (world != null && !world.isRemote) {
            EntityMovementChangeLog.dropChunk(world, self.x, self.z);
        }
    }
}
