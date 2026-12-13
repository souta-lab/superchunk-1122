package dev.superchunk.lithium.upstream.common.shapes;

import dev.superchunk.lithium.upstream.common.shapes.lists.OffsetFractionalDoubleList;
import it.unimi.dsi.fastutil.doubles.DoubleList;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.MathHelper;

/**
 * An efficient implementation for a shape with one simple cuboid.
 * This is an alternative to VoxelShapeSimpleCube with extra hitboxes inside.
 * Vanilla has extra hitboxes at steps of 1/8th or 1/4th of a block depending on the exact coordinates of the shape.
 * We are mimicking the effect on collisions here, as otherwise some contraptions would not behave like vanilla.
 * <p>
 * 1.12.2 adaptation: the cuboid itself is the inherited {@link AxisAlignedBB}; the segment-wall penetration
 * calculation is retained, with the 1.21 {@code AxisCycle} parameter replaced by an axis index (0 = X, 1 = Y, 2 = Z).
 */
public class VoxelShapeAlignedCuboid extends VoxelShapeSimpleCube {
    //EPSILON for use in cases where it must be a lot smaller than 1/256 and larger than EPSILON
    static final double LARGE_EPSILON = 10 * EPSILON;

    //In bit-aligned shapes the bitset adds segments are between minX/Y/Z and maxX/Y/Z.
    //Segments all have the same size. There is an additional collision box between two adjacent segments (if both are inside the shape)
    protected final byte xyzResolution;

    public VoxelShapeAlignedCuboid(double minX, double minY, double minZ, double maxX, double maxY, double maxZ, int xRes, int yRes, int zRes) {
        super(minX, minY, minZ, maxX, maxY, maxZ);

        if (xRes > 3 || yRes > 3 || zRes > 3 || xRes < 0 || yRes < 0 || zRes < 0) {
            throw new IllegalArgumentException("Resolution must be between 0 and 3");
        }

        this.xyzResolution = (byte) (xRes << 4 | yRes << 2 | zRes);
    }

    /**
     * Constructor for use in offset() calls.
     */
    public VoxelShapeAlignedCuboid(double minX, double minY, double minZ, double maxX, double maxY, double maxZ, byte xyzResolution) {
        super(minX, minY, minZ, maxX, maxY, maxZ);
        this.xyzResolution = xyzResolution;
    }

    @Override
    public VoxelShapeAlignedCuboidOffset move(double x, double y, double z) {
        return new VoxelShapeAlignedCuboidOffset(this, x, y, z);
    }

    @Override
    public double collideX(int axis, AxisAlignedBB box, double maxDist) {
        if (Math.abs(maxDist) < EPSILON) {
            return 0.0D;
        }

        double penetration = this.calculatePenetration(axis, box, maxDist);

        if ((penetration != maxDist) && this.intersects(axis, box)) {
            return penetration;
        }

        return maxDist;
    }

    private double calculatePenetration(int axis, AxisAlignedBB box, double maxDist) {
        switch (axis) {
            case 0:
                return VoxelShapeAlignedCuboid.calculatePenetration(this.minX, this.maxX, this.getXSegments(), box.minX, box.maxX, maxDist);
            case 2:
                return VoxelShapeAlignedCuboid.calculatePenetration(this.minZ, this.maxZ, this.getZSegments(), box.minZ, box.maxZ, maxDist);
            case 1:
                return VoxelShapeAlignedCuboid.calculatePenetration(this.minY, this.maxY, this.getYSegments(), box.minY, box.maxY, maxDist);
            default:
                throw new IllegalArgumentException();
        }
    }

    /**
     * Determine how far the movement is possible.
     */
    private static double calculatePenetration(double aMin, double aMax, final int segmentsPerUnit, double bMin, double bMax, double maxDist) {
        double gap;

        if (maxDist > 0.0D) {
            gap = aMin - bMax;

            if (gap >= -EPSILON) {
                //outside the shape/within margin, move up to/back to boundary
                return Math.min(gap, maxDist);
            } else {
                //already far enough inside this shape to not collide with the surface
                if (segmentsPerUnit == 1) {
                    //no extra segments to collide with, because only one segment in total
                    return maxDist;
                }
                //extra segment walls / hitboxes inside this shape, evenly spaced out in 0..1
                //round to the next segment wall, but with epsilon margin like vanilla
                double wallPos = MathHelper.ceil((bMax - EPSILON) * segmentsPerUnit) / (double) segmentsPerUnit;
                //only use the wall when it is actually inside the shape, and not a border / outside the shape
                if (wallPos < aMax - LARGE_EPSILON) {
                    return Math.min(maxDist, wallPos - bMax);
                }
                return maxDist;
            }
        } else {
            //whole code again, just negated for the other direction
            gap = aMax - bMin;

            if (gap <= EPSILON) {
                //outside the shape/within margin, move up to/back to boundary
                return Math.max(gap, maxDist);
            } else {
                //already far enough inside this shape to not collide with the surface
                if (segmentsPerUnit == 1) {
                    //no extra segments to collide with, because only one segment in total
                    return maxDist;
                }
                //extra segment walls / hitboxes inside this shape, evenly spaced out in 0..1
                //round to the next segment wall, but with epsilon margin like vanilla
                double wallPos = MathHelper.floor((bMin + EPSILON) * segmentsPerUnit) / (double) segmentsPerUnit;
                //only use the wall when it is actually inside the shape, and not a border / outside the shape
                if (wallPos > aMin + LARGE_EPSILON) {
                    return Math.max(maxDist, wallPos - bMin);
                }
                return maxDist;
            }
        }
    }

    public DoubleList getCoords(EnumFacing.Axis axis) {
        switch (axis) {
            case X:
                return new OffsetFractionalDoubleList(this.getXSegments(), 0.0D);
            case Y:
                return new OffsetFractionalDoubleList(this.getYSegments(), 0.0D);
            case Z:
                return new OffsetFractionalDoubleList(this.getZSegments(), 0.0D);
        }
        throw new IllegalArgumentException();
    }

    protected double get(EnumFacing.Axis axis, int index) {
        switch (axis) {
            case X:
                return (double) index / (double) this.getXSegments();
            case Y:
                return (double) index / (double) this.getYSegments();
            case Z:
                return (double) index / (double) this.getZSegments();
        }
        throw new IllegalArgumentException();
    }

    protected int findIndex(EnumFacing.Axis axis, double coord) {
        int i;
        switch (axis) {
            case X:
                i = this.getXSegments();
                break;
            case Y:
                i = this.getYSegments();
                break;
            case Z:
                i = this.getZSegments();
                break;
            default:
                throw new IllegalArgumentException();
        }
        return MathHelper.clamp(MathHelper.floor(coord * (double) i), -1, i);
    }

    protected int getXSegments() {
        return 1 << (this.xyzResolution >>> 4);
    }

    protected int getYSegments() {
        return 1 << ((this.xyzResolution >>> 2) & 3);
    }

    protected int getZSegments() {
        return 1 << (this.xyzResolution & 3);
    }
}
