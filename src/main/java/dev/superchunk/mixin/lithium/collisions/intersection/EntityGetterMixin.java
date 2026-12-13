// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.collisions.intersection;

import net.minecraft.entity.Entity;
import net.minecraft.util.EntitySelectors;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import javax.annotation.Nullable;
import java.util.List;

/**
 * 1.12.2 reading: there is no EntityGetter interface; its
 * getEntityCollisions/getEntities pair lives in World#getCollisionBoxes,
 * which calls World#getEntitiesWithinAABBExcludingEntity(entity, aabb.grow(0.25D)).
 * Upstream redirects EntityGetter#getEntities to
 * WorldHelper#getOtherEntitiesForCollision (predicate-filtered section
 * query). The 1.12.2 form below preserves the observable contract
 * (NOT_SPECTATING-filtered, excluding `entity`) through
 * World#getEntitiesInAABBexcluding, the per-chunk
 * Chunk#getEntitiesWithinAABBForEntity path. The EntitySectionStorage
 * fast path itself has no 1.12.2 equivalent (see EntitySectionMixin).
 * TODO(verify): injection point (World#getCollisionBoxes INVOKE target)
 */
@Mixin(World.class)
public abstract class EntityGetterMixin {

    @Redirect(
            method = "getCollisionBoxes",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;getEntitiesWithinAABBExcludingEntity(Lnet/minecraft/entity/Entity;Lnet/minecraft/util/math/AxisAlignedBB;)Ljava/util/List;")
    )
    private List<Entity> getCollisionEntities(World instance, @Nullable Entity entity, AxisAlignedBB box) {
        return instance.getEntitiesInAABBexcluding(entity, box, EntitySelectors.NOT_SPECTATING);
    }
}
