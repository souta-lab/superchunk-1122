package dev.superchunk.lithium.upstream.common.shapes;

import net.minecraft.util.math.AxisAlignedBB;

/**
 * Provides a simple interface for directly querying intersections against a shape. This can be used instead of the
 * expensive shape-join intersection test in collision detection and resolution.
 * <p>
 * 1.12.2 adaptation: 1.21's {@code VoxelShape} has no equivalent; the shape is represented by a single
 * {@link AxisAlignedBB} (see {@code dev.superchunk.lithium.CollisionShapeCache} for the list-of-boxes form).
 */
public interface VoxelShapeCaster {
    /**
     * Checks whether an entity's bounding box collides with this shape translated to the given coordinates.
     *
     * @param box    The entity's bounding box
     * @param blockX The x-coordinate of this shape
     * @param blockY The y-coordinate of this shape
     * @param blockZ The z-coordinate of this shape
     * @return True if the box intersects with this shape, otherwise false
     */
    boolean intersects(AxisAlignedBB box, double blockX, double blockY, double blockZ);
}
