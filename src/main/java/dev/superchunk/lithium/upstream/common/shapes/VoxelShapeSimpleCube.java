package dev.superchunk.lithium.upstream.common.shapes;

import it.unimi.dsi.fastutil.doubles.DoubleArrayList;
import it.unimi.dsi.fastutil.doubles.DoubleList;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;

import java.util.Collections;
import java.util.List;

/**
 * An efficient representation of a shape with one simple cuboid. Since there are only ever two vertices in a
 * single cuboid, simple comparison logic picks between start and end points, and the penetration calculation is
 * simplified accordingly.
 * <p>
 * 1.12.2 adaptation: instead of extending 1.21's {@code VoxelShape} (backed by a {@code DiscreteVoxelShape}), this
 * class <em>is</em> the single {@link AxisAlignedBB} of the cuboid — the equivalent form used by
 * {@code dev.superchunk.lithium.CollisionShapeCache}. The 1.21 {@code AxisCycle} parameter of the penetration
 * queries is replaced by a plain axis index (0 = X, 1 = Y, 2 = Z); there is no {@code AxisCycle} in 1.12.2.
 */
public class VoxelShapeSimpleCube extends AxisAlignedBB implements VoxelShapeCaster {
    static final double EPSILON = 1.0E-7D;

    public final boolean isTiny;

    public VoxelShapeSimpleCube(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        super(minX, minY, minZ, maxX, maxY, maxZ);

        this.isTiny =
                this.minX + 3 * EPSILON >= this.maxX ||
                        this.minY + 3 * EPSILON >= this.maxY ||
                        this.minZ + 3 * EPSILON >= this.maxZ;
    }

    public VoxelShapeSimpleCube move(double x, double y, double z) {
        return new VoxelShapeSimpleCube(this.minX + x, this.minY + y, this.minZ + z, this.maxX + x, this.maxY + y, this.maxZ + z);
    }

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
                return VoxelShapeSimpleCube.calculatePenetration(this.minX, this.maxX, box.minX, box.maxX, maxDist);
            case 2:
                return VoxelShapeSimpleCube.calculatePenetration(this.minZ, this.maxZ, box.minZ, box.maxZ, maxDist);
            case 1:
                return VoxelShapeSimpleCube.calculatePenetration(this.minY, this.maxY, box.minY, box.maxY, maxDist);
            default:
                throw new IllegalArgumentException();
        }
    }

    boolean intersects(int axis, AxisAlignedBB box) {
        switch (axis) {
            case 0:
                return lessThan(this.minY, box.maxY) && lessThan(box.minY, this.maxY) && lessThan(this.minZ, box.maxZ) && lessThan(box.minZ, this.maxZ);
            case 2:
                return lessThan(this.minX, box.maxX) && lessThan(box.minX, this.maxX) && lessThan(this.minY, box.maxY) && lessThan(box.minY, this.maxY);
            case 1:
                return lessThan(this.minZ, box.maxZ) && lessThan(box.minZ, this.maxZ) && lessThan(this.minX, box.maxX) && lessThan(box.minX, this.maxX);
            default:
                throw new IllegalArgumentException();
        }
    }

    private static double calculatePenetration(double a1, double a2, double b1, double b2, double maxDist) {
        double penetration;

        if (maxDist > 0.0D) {
            penetration = a1 - b2;

            if ((penetration < -EPSILON) || (maxDist < penetration)) {
                //already far enough inside this shape to not collide with the surface or
                //outside the shape and still far enough away for no collision at all
                return maxDist;
            }
            //allow moving up to the shape but not into it. This also includes going backwards by at most EPSILON.
        } else {
            //whole code again, just negated for the other direction
            penetration = a2 - b1;

            if ((penetration > EPSILON) || (maxDist > penetration)) {
                return maxDist;
            }
        }

        return penetration;
    }

    public List<AxisAlignedBB> toAabbs() {
        return Collections.singletonList(this.bounds());
    }

    public AxisAlignedBB bounds() {
        return this;
    }

    public double min(EnumFacing.Axis axis) {
        return (axis == net.minecraft.util.EnumFacing.Axis.X ? this.minX : axis == net.minecraft.util.EnumFacing.Axis.Y ? this.minY : this.minZ);
    }

    public double max(EnumFacing.Axis axis) {
        return (axis == net.minecraft.util.EnumFacing.Axis.X ? this.maxX : axis == net.minecraft.util.EnumFacing.Axis.Y ? this.maxY : this.maxZ);
    }

    protected double get(EnumFacing.Axis axis, int index) {
        if ((index < 0) || (index > 1)) {
            throw new ArrayIndexOutOfBoundsException();
        }

        switch (axis) {
            case X:
                return (index == 0) ? this.minX : this.maxX;
            case Y:
                return (index == 0) ? this.minY : this.maxY;
            case Z:
                return (index == 0) ? this.minZ : this.maxZ;
        }

        throw new IllegalArgumentException();
    }

    public DoubleList getCoords(EnumFacing.Axis axis) {
        switch (axis) {
            case X:
                return DoubleArrayList.wrap(new double[]{this.minX, this.maxX});
            case Y:
                return DoubleArrayList.wrap(new double[]{this.minY, this.maxY});
            case Z:
                return DoubleArrayList.wrap(new double[]{this.minZ, this.maxZ});
        }

        throw new IllegalArgumentException();
    }

    public boolean isEmptyShape() {
        return (this.minX >= this.maxX) || (this.minY >= this.maxY) || (this.minZ >= this.maxZ);
    }

    protected int findIndex(EnumFacing.Axis axis, double coord) {
        if (coord < this.min(axis)) {
            return -1;
        }

        if (coord >= this.max(axis)) {
            return 1;
        }

        return 0;
    }

    private static boolean lessThan(double a, double b) {
        return (a + EPSILON) < b;
    }

    @Override
    public boolean intersects(AxisAlignedBB box, double blockX, double blockY, double blockZ) {
        return ((box.minX + 1e-7) < (this.maxX + blockX)) && ((box.maxX - 1e-7) > (this.minX + blockX)) &&
                ((box.minY + 1e-7) < (this.maxY + blockY)) && ((box.maxY - 1e-7) > (this.minY + blockY)) &&
                ((box.minZ + 1e-7) < (this.maxZ + blockZ)) && ((box.maxZ - 1e-7) > (this.minZ + blockZ));
    }
}
