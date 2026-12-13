// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
// NO 1.12.2 EQUIVALENT: Entity has no levelCallback/EntityInLevelCallback in 1.12.2 (setPos-based movement only, no section tracking).
package dev.superchunk.mixin.lithium.hopper;

import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * 1.21: @Accessor("levelCallback") EntityInLevelCallback getChangeListener() on Entity.
 * 1.12.2 Entity has no levelCallback / EntityInLevelCallback (no EntitySection movement
 * tracking). NO EQUIVALENT field; accessor kept as Object placeholder with TODO(verify) so
 * call sites (AbstractMinecartMixin, EntityDataAccessorMixin) retain upstream shape.
 * TODO(verify): tracking category must supply the 1.12.2 movement-listener field or drop these.
 */
@Mixin(Entity.class)
public interface EntityAccessor {

    @Accessor(value = "levelCallback", remap = false)
    Object getChangeListener();
}
