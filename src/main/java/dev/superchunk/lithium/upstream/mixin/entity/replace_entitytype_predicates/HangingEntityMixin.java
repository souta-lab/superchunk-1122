package dev.superchunk.lithium.upstream.mixin.entity.replace_entitytype_predicates;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityHanging;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.List;
import com.google.common.base.Predicate;

// 1.12.2 adaptation: HangingEntity.survives() -> EntityHanging.onValidSurface();
// HANGING_ENTITY -> IS_HANGING_ENTITY; World.getEntities -> getEntitiesInAABBexcluding.
@Mixin(EntityHanging.class)
public abstract class HangingEntityMixin {
    @Shadow
    @Final
    protected static Predicate<Entity> IS_HANGING_ENTITY;

    @Redirect(
            method = "onValidSurface",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/World;getEntitiesInAABBexcluding(Lnet/minecraft/entity/Entity;Lnet/minecraft/util/math/AxisAlignedBB;Lcom/google/common/base/Predicate;)Ljava/util/List;"
            )
    )
    private List<Entity> getAbstractDecorationEntities(World world, Entity excluded, AxisAlignedBB box, Predicate<? super Entity> predicate) {
        if (predicate == IS_HANGING_ENTITY) {
            // 1.12.2 adaptation (q-0263): see ArmorStandMixin in this package.
            java.util.List<EntityHanging> hangings = new java.util.ArrayList<>();
            for (EntityHanging e : world.getEntitiesWithinAABB(EntityHanging.class, box)) {
                if (e != excluded) {
                    hangings.add(e);
                }
            }
            return (List) hangings;
        }

        return world.getEntitiesInAABBexcluding(excluded, box, predicate);
    }
}
