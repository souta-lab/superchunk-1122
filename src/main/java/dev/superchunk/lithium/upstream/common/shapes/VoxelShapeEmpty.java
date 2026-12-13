package dev.superchunk.lithium.upstream.common.shapes;

import net.minecraft.util.math.AxisAlignedBB;

/**
 * An efficient implementation for a shape with no vertices. In 1.12.2 the shape is represented by an
 * {@link AxisAlignedBB} with inverted bounds; {@link #isEmpty()} / {@link #intersects} keep the constant answers
 * the empty 1.21 VoxelShape returned.
 */
public class VoxelShapeEmpty extends AxisAlignedBB implements VoxelShapeCaster {
    public static final VoxelShapeEmpty INSTANCE = new VoxelShapeEmpty();

    public VoxelShapeEmpty() {
        super(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY);
    }

    public double collideX(int axis, AxisAlignedBB box, double maxDist) {
        return maxDist;
    }

    public boolean intersects(AxisAlignedBB box, double blockX, double blockY, double blockZ) {
        return false;
    }

    // (no @Override: 1.12.2 AxisAlignedBB has no isEmpty())
    public boolean isEmpty() {
        return true;
    }
}
