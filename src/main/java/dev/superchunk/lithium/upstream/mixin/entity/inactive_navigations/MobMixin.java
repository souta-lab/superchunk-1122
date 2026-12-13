package dev.superchunk.lithium.upstream.mixin.entity.inactive_navigations;

import dev.superchunk.lithium.upstream.common.entity.NavigatingEntity;
import dev.superchunk.lithium.upstream.common.world.ServerWorldExtended;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.pathfinding.PathNavigate;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// 1.12.2 adaptation: Mob -> EntityLiving, PathNavigation -> PathNavigate,
// getNavigation() -> getNavigator(), level() -> world field.
@Mixin(EntityLiving.class)
// 1.12.2 adaptation (q-0263): see equipment_tracking MobMixin - extend the target's
// superclass instead of the target class itself.
public abstract class MobMixin extends EntityLivingBase implements NavigatingEntity {
    @Unique
    private PathNavigate registeredNavigation;

    protected MobMixin(World worldIn) {
        super(worldIn);
    }

    @Shadow
    public abstract PathNavigate getNavigator();

    @Override
    public boolean lithium$isRegisteredToWorld() {
        return this.registeredNavigation != null;
    }

    @Override
    public void lithium$setRegisteredToWorld(PathNavigate navigation) {
        this.registeredNavigation = navigation;
    }

    @Override
    public PathNavigate lithium$getRegisteredNavigation() {
        return this.registeredNavigation;
    }

    @Inject(method = "startRiding", at = @At("RETURN"))
    private void onNavigationReplacement(Entity entity, boolean force, CallbackInfoReturnable<Boolean> cir) {
        this.lithium$updateNavigationRegistration();
    }

    @Override
    public void lithium$updateNavigationRegistration() {
        if (this.lithium$isRegisteredToWorld()) {
            PathNavigate navigation = this.getNavigator();
            if (this.registeredNavigation != navigation && navigation != null) {
                ((ServerWorldExtended) this.world).lithium$setNavigationInactive((EntityLiving) (Object) this);
                this.registeredNavigation = navigation;

                if (navigation.getPath() != null) {
                    ((ServerWorldExtended) this.world).lithium$setNavigationActive((EntityLiving) (Object) this);
                }
            }
        }
    }
}
