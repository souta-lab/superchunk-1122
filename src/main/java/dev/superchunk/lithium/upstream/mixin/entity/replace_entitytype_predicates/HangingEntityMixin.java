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
import java.util.function.Predicate;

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
                    target = "Lnet/minecraft/world/World;getEntitiesInAABBexcluding(Lnet/minecraft/entity/Entity;Lnet/minecraft/util/math/AxisAlignedBB;Ljava/util/function/Predicate;)Ljava/util/List;"
            )
    )
    private List<Entity> getAbstractDecorationEntities(World world, Entity excluded, AxisAlignedBB box, Predicate<? super Entity> predicate) {
        if (predicate == IS_HANGING_ENTITY) {
            return (List) world.getEntitiesWithinAABB(EntityHanging.class, box, new Predicate<EntityHanging>() {
                @Override
                public boolean test(EntityHanging entity) {
                    return entity != excluded;
                }
            });
        }

        return world.getEntitiesInAABBexcluding(excluded, box, predicate);
    }
}
