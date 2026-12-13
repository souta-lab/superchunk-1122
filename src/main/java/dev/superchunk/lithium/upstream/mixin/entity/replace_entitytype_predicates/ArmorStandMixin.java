package dev.superchunk.lithium.upstream.mixin.entity.replace_entitytype_predicates;

import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityArmorStand;
import net.minecraft.entity.item.EntityMinecart;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.List;
import com.google.common.base.Predicate;

// 1.12.2 adaptation: ArmorStand.pushEntities() -> EntityArmorStand.collideWithNearbyEntities();
// RIDABLE_MINECARTS -> IS_RIDEABLE_MINECART (EntityMinecart.canBeRidden() replaces
// AbstractMinecart.Type.RIDEABLE); World.getEntities -> getEntitiesInAABBexcluding.
@Mixin(EntityArmorStand.class)
public class ArmorStandMixin {
    @Shadow
    @Final
    private static Predicate<Entity> IS_RIDEABLE_MINECART;

    @Redirect(
            method = "collideWithNearbyEntities",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/World;getEntitiesInAABBexcluding(Lnet/minecraft/entity/Entity;Lnet/minecraft/util/math/AxisAlignedBB;Lcom/google/common/base/Predicate;)Ljava/util/List;"
            )
    )
    private List<Entity> getMinecartsDirectly(World world, Entity excluded, AxisAlignedBB box, Predicate<? super Entity> predicate) {
        if (predicate == IS_RIDEABLE_MINECART) {
            // 1.12.2 adaptation (q-0263): no Predicate overload of getEntitiesWithinAABB
            // with a Guava predicate for a class query here; query by class and filter.
            java.util.List<EntityMinecart> minecarts = new java.util.ArrayList<>();
            for (EntityMinecart e : world.getEntitiesWithinAABB(EntityMinecart.class, box)) {
                if (e != excluded && e.canBeRidden()) {
                    minecarts.add(e);
                }
            }
            return (List) minecarts;
        }

        return world.getEntitiesInAABBexcluding(excluded, box, predicate);
    }
}
