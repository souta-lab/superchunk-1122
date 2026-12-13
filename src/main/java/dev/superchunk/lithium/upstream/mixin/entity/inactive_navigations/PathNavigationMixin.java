package dev.superchunk.lithium.upstream.mixin.entity.inactive_navigations;

import dev.superchunk.lithium.upstream.common.entity.NavigatingEntity;
import dev.superchunk.lithium.upstream.common.world.ServerWorldExtended;
import net.minecraft.entity.EntityLiving;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathNavigate;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// 1.12.2 adaptation: PathNavigation -> PathNavigate (fields mob->entity, level->world, path->currentPath).
// 1.21 recomputePath()/moveTo(Path,double) hooks -> setPath(...) (covers getPathTo* + setPath flow and
// null-path clearing) and clearPath() (covers stop()).
@Mixin(PathNavigate.class)
public abstract class PathNavigationMixin {

    @Shadow
    @Final
    protected World world;

    @Shadow
    protected Path currentPath;

    @Shadow
    @Final
    protected EntityLiving entity;

    @Inject(method = "setPath", at = @At("RETURN"))
    private void updateListeningState(Path path, double speed, CallbackInfoReturnable<Boolean> cir) {
        if (((NavigatingEntity) this.entity).lithium$isRegisteredToWorld()) {
            if (this.currentPath == null) {
                ((ServerWorldExtended) this.world).lithium$setNavigationInactive(this.entity);
            } else {
                ((ServerWorldExtended) this.world).lithium$setNavigationActive(this.entity);
            }
        }
    }

    @Inject(method = "clearPath", at = @At("RETURN"))
    private void stopListening(CallbackInfo ci) {
        if (((NavigatingEntity) this.entity).lithium$isRegisteredToWorld()) {
            ((ServerWorldExtended) this.world).lithium$setNavigationInactive(this.entity);
        }
    }
}
