package dev.superchunk.lithium.tracking.entity;

import net.minecraft.entity.Entity;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.world.World;

import javax.annotation.Nullable;

/**
 * q-superchunk-port-0280: collider variant, provided for parity with the
 * upstream tracker family (upstream used it for entity-collision sleeping
 * checks). It has no consumer in the 1.12.2 tree yet; the class is complete
 * against the adapted base so a future consumer needs no new tracking
 * machinery.
 */
public class SectionedColliderEntityMovementTracker extends SectionedEntityMovementTracker<Entity> {

    protected SectionedColliderEntityMovementTracker(World world, AxisAlignedBB box, Class<Entity> clazz) {
        super(world, box, clazz);
    }

    public static SectionedColliderEntityMovementTracker registerAt(World world, AxisAlignedBB box, Class<Entity> clazz) {
        return EntityMovementTrackers.registerCanonical(new SectionedColliderEntityMovementTracker(world, box, clazz));
    }

    @Override
    @Nullable
    protected Entity convert(Entity entity) {
        return this.clazz.isInstance(entity) ? entity : null;
    }
}
