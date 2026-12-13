package dev.superchunk.lithium.upstream.mixin.entity.replace_entitytype_predicates;

import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityMinecart;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.List;

// 1.12.2 adaptation: AbstractMinecart -> EntityMinecart (single class, no abstract superclass);
// tick() -> onUpdate(); World.getEntities(except, box) -> getEntitiesWithinAABBExcludingEntity.
@Mixin(EntityMinecart.class)
public class AbstractMinecartMixin {

    @Redirect(
            method = "onUpdate",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/World;getEntitiesWithinAABBExcludingEntity(Lnet/minecraft/entity/Entity;Lnet/minecraft/util/math/AxisAlignedBB;)Ljava/util/List;"
            )
    )
    private List<EntityMinecart> getOtherAbstractMinecarts(World world, Entity except, AxisAlignedBB box) {
        return world.getEntitiesWithinAABB(EntityMinecart.class, box, new java.util.function.Predicate<EntityMinecart>() {
            @Override
            public boolean test(EntityMinecart entity) {
                return entity != except;
            }
        });
    }
}
