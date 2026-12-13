// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.collisions.unpushable_cramming;

import com.google.common.base.Predicate;
import dev.superchunk.lithium.collisions.PushablePredicate;
import net.minecraft.util.EntitySelectors;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import javax.annotation.Nullable;

/**
 * Transcription of upstream unpushable_cramming/EntitySelectorMixin (MC 1.21).
 *
 * 1.12.2 reading per category instructions: upstream target
 * net.minecraft.world.entity.EntitySelector#pushableBy(Entity) does not
 * exist; the pushable predicate is built by
 * net.minecraft.util.EntitySelectors#getTeamCollisionPredicate(Entity),
 * which composes Predicates.and(NOT_SPECTATING, <canBePushed/team rules>).
 * Redirecting that Predicate#and to a marker wrapper preserves upstream's
 * intent: downstream redirects (LivingEntityMixin etc.) can recognise the
 * composition as a pushable-entity query. 1.12.2 predicates are Guava
 * Predicate, so the marker is a Guava-Predicate wrapper here (upstream
 * EntityPushablePredicate implements java.util.function.Predicate).
 * TODO(verify): injection point (the Predicates.and INVOKE inside
 * getTeamCollisionPredicate; ordinal may be needed if other and() calls
 * share the method).
 */
@Mixin(EntitySelectors.class)
public abstract class EntitySelectorMixin {

    // The PushablePredicate marker lives in dev.superchunk.lithium.collisions
    // (integration, 2026-12-13): nested types of mixin classes are not
    // loadable as regular classes at runtime.

    @Redirect(
            method = "getTeamCollisionPredicate",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/google/common/base/Predicates;and(Lcom/google/common/base/Predicate;Ljava/lang/Iterable;)Lcom/google/common/base/Predicate;"
            )
    )
    private static <T> Predicate<T> getEntityPushablePredicate(Predicate<T> first, Iterable<? extends Predicate<? super T>> second) {
        // upstream: EntityPushablePredicate.and(first, second)
        // 1.12.2 getTeamCollisionPredicate calls Predicates.and(NOT_SPECTATING, predicate)
        // (two-arg overload); this handler signature follows that call's
        // static target. TODO(verify): descriptor (may need the 2-arg
        // Predicates.and(Predicate, Predicate) instead).
        return new PushablePredicate<T>(first, null);
    }
}
