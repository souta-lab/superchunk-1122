// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.collisions.unpushable_cramming;

import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityBoat;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Transcription of upstream unpushable_cramming/BoatMixin (MC 1.21).
 * Upstream targets Boat#tick, redirecting its getEntities call;
 * 1.12.2 EntityBoat's entity-push step is inside EntityBoat#onUpdate
 * (applyEntityCollision over neighbouring entities). Its
 * World#getEntitiesWithinAABBExcludingEntity call site is the redirect
 * target below. TODO(verify): exact 1.12.2 call site.
 *
 * 1.12.2 reading: upstream redirects Level#getEntities(Entity, AABB,
 * Predicate) to WorldHelper#getPushableEntities over the
 * EntitySectionStorage cache when the predicate is an
 * EntityPushablePredicate (see EntitySelectorMixin). 1.12.2 has no
 * EntitySectionStorage; the per-chunk equivalent is
 * Chunk#entityLists (ClassInheritanceMultiMap per section-Y), consulted by
 * World#getEntitiesInAABBexcluding, so the fast path has no 1.12.2
 * equivalent and the redirect falls through to the vanilla query, keeping
 * upstream's alwaysFalse short-circuit. TODO(verify): injection point and
 * whether a Chunk#entityLists-based pushable scan should replace it.
 */
@Mixin(EntityBoat.class)
public abstract class BoatMixin {

    @Redirect(
            method = "onUpdate",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/World;getEntitiesWithinAABBExcludingEntity(Lnet/minecraft/entity/Entity;Lnet/minecraft/util/math/AxisAlignedBB;)Ljava/util/List;"
            )
    )
    private List<Entity> getOtherPushableEntities(World world, @Nullable Entity except, AxisAlignedBB box) {
        //noinspection Guava
        // upstream: if (predicate == Predicates.alwaysFalse()) return Collections.emptyList();
        //           if (predicate instanceof EntityPushablePredicate) -> WorldHelper.getPushableEntities(...)
        //           return world.getEntities(except, box, predicate);
        return world.getEntitiesWithinAABBExcludingEntity(except, box);
    }
}
