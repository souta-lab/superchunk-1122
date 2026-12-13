package dev.superchunk.lithium.tracking.entity;

import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.world.World;

import javax.annotation.Nullable;

/**
 * q-superchunk-port-0280: item-entity variant (hopper capture fast path).
 * Mirrors vanilla {@code TileEntityHopper#getCaptureItems}, which is
 * {@code getEntitiesWithinAABB(EntityItem.class, box, IS_ALIVE)}: an entity
 * qualifies when it is alive and its bounding box intersects the box.
 */
public class SectionedItemEntityMovementTracker<S> extends SectionedEntityMovementTracker<S> {

    protected SectionedItemEntityMovementTracker(World world, AxisAlignedBB box, Class<S> clazz) {
        super(world, box, clazz);
    }

    public static <S> SectionedItemEntityMovementTracker<S> registerAt(World world, AxisAlignedBB box, Class<S> clazz) {
        return EntityMovementTrackers.registerCanonical(new SectionedItemEntityMovementTracker<>(world, box, clazz));
    }

    @Override
    @Nullable
    protected S convert(Entity entity) {
        if (entity instanceof EntityItem && entity.isEntityAlive() && this.clazz.isInstance(entity)) {
            return this.clazz.cast(entity);
        }
        return null;
    }
}
