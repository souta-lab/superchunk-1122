// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.collisions.intersection;

import dev.superchunk.lithium.entity.LithiumEntityCollisions;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import javax.annotation.Nullable;

/**
 * Replaces collision testing methods with jumps to our own (faster) entity
 * collision testing code.
 *
 * 1.12.2 reading: upstream overrides Level#noCollision(Entity, AABB).
 * 1.12.2 World has no noCollision; the block-collision-only query is
 * World#collidesWithAnyBlock(AABB) (which internally runs the
 * getCollisionBoxes(..., true, ...) path). Injecting at its HEAD with the
 * upstream body (blocks -> hard entities -> world border) preserves the
 * intent; note collidesWithAnyBlock takes no entity, so entity passes null
 * and the world-border leg (which needs an entity) is skipped, exactly as
 * upstream's `entity != null` guard dictates.
 * TODO(verify): injection point / whether Entity#isCollidable-style
 * callers (World#getCollisionBoxes with p_191504_3_=true) should be the
 * target instead.
 */
@Mixin(World.class)
public abstract class LevelMixin {

    @Inject(method = "collidesWithAnyBlock", at = @At("HEAD"), cancellable = true)
    private void lithium$noCollision(AxisAlignedBB box, CallbackInfoReturnable<Boolean> cir) {
        World world = (World) (Object) this;
        boolean ret = !LithiumEntityCollisions.doesBoxCollideWithBlocks(world, null, box);

        if (ret) {
            ret = !LithiumEntityCollisions.doesBoxCollideWithHardEntities(world, null, box);
        }

        // upstream: if (ret && entity != null) ret = !doesBoxCollideWithWorldBorder(...)
        // collidesWithAnyBlock has no entity: leg skipped (see class comment).

        cir.setReturnValue(ret);
    }

    // Upstream original, kept for reference (1.21 signature):
    //   @Override public boolean noCollision(@Nullable Entity entity, AABB box) {
    //       boolean ret = !LithiumEntityCollisions.doesBoxCollideWithBlocks((Level)(Object)this, entity, box);
    //       if (ret) ret = !LithiumEntityCollisions.doesBoxCollideWithHardEntities(this, entity, box);
    //       if (ret && entity != null) ret = !LithiumEntityCollisions.doesBoxCollideWithWorldBorder(this, entity, box);
    //       return ret;
    //   }
}
