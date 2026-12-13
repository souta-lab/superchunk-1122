package dev.superchunk.lithium.tracking.entity;

import net.minecraft.entity.Entity;
import net.minecraft.inventory.IInventory;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.world.World;

import javax.annotation.Nullable;

/**
 * q-superchunk-port-0280: inventory-entity variant (hopper extract/insert
 * fast paths). Mirrors the entity half of vanilla
 * {@code TileEntityHopper#getInventoryAtPosition}, which scans with
 * {@code EntitySelectors.HAS_INVENTORY}: an entity qualifies when it is an
 * {@link IInventory} and alive. (1.12.2's
 * {@code ClassInheritanceMultiMap#getByClass} cannot be used for this:
 * it rejects interface classes, so the base class iterates the section
 * lists directly.)
 */
public class SectionedInventoryEntityMovementTracker<S> extends SectionedEntityMovementTracker<S> {

    protected SectionedInventoryEntityMovementTracker(World world, AxisAlignedBB box, Class<S> clazz) {
        super(world, box, clazz);
    }

    public static <S> SectionedInventoryEntityMovementTracker<S> registerAt(World world, AxisAlignedBB box, Class<S> clazz) {
        return EntityMovementTrackers.registerCanonical(new SectionedInventoryEntityMovementTracker<>(world, box, clazz));
    }

    @Override
    @Nullable
    protected S convert(Entity entity) {
        if (entity instanceof IInventory && entity.isEntityAlive() && this.clazz.isInstance(entity)) {
            return this.clazz.cast(entity);
        }
        return null;
    }
}
