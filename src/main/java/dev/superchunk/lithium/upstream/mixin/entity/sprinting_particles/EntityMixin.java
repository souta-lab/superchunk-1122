package dev.superchunk.lithium.upstream.mixin.entity.sprinting_particles;

import net.minecraft.entity.Entity;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// 1.12.2 adaptation: 1.21 redirected Entity.canSpawnSprintParticle() inside baseTick.
// 1.12.2 inlines the sprint check in spawnRunningParticles() (called from onEntityUpdate);
// skip it entirely on the server side, where particles are never spawned.
@Mixin(Entity.class)
public abstract class EntityMixin {

    @Shadow
    public World world;

    @Inject(method = "spawnRunningParticles", at = @At("HEAD"), cancellable = true)
    private void skipParticlesOnServerSide(CallbackInfo ci) {
        if (!this.world.isRemote) {
            ci.cancel();
        }
    }
}
