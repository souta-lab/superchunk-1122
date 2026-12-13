package dev.superchunk.lithium.upstream.common.shapes;

import it.unimi.dsi.fastutil.doubles.DoubleArrayList;
import it.unimi.dsi.fastutil.doubles.DoubleComparators;
import it.unimi.dsi.fastutil.doubles.DoubleList;
import it.unimi.dsi.fastutil.doubles.DoubleOpenHashSet;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.Vec3d;

import java.util.BitSet;
import java.util.List;
import java.util.Optional;

/**
 * 1.12.2 adaptation: the colliding shape is a list of {@link AxisAlignedBB} boxes (the 1.12.2 equivalent of a
 * 1.21 VoxelShape, see {@code dev.superchunk.lithium.CollisionShapeCache}) instead of one VoxelShape backed by a
 * {@code BitSetDiscreteVoxelShape}. The point-set/grid construction is unchanged; the closest-point search runs
 * directly over the filled grid cells' corners instead of constructing a temporary VoxelShape.
 */
public class VoxelShapeHelper {

    /**
     * Get the closest point to the target point that is inside the colliding boxes but not inside any of the boxes.
     *
     * @param target The target point
     * @param collidingBoxes The boxes that the point must be inside
     * @param boxes The boxes that the point must not be inside
     * @return The closest point to the target point that is inside the colliding boxes but not inside any of the boxes
     */
    public static Optional<Vec3d> getClosestPointTo(Vec3d target, List<AxisAlignedBB> collidingBoxes, List<AxisAlignedBB> boxes) {
        if (collidingBoxes.isEmpty()) {
            return Optional.empty();
        }
        // First create a shape that contains the volume: collidingBoxes \ boxes

        // Create the point positions for x, y and z:
        DoubleOpenHashSet xPoints = new DoubleOpenHashSet();
        DoubleOpenHashSet yPoints = new DoubleOpenHashSet();
        DoubleOpenHashSet zPoints = new DoubleOpenHashSet();

        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (AxisAlignedBB collidingBox : collidingBoxes) {
            xPoints.add(collidingBox.minX);
            xPoints.add(collidingBox.maxX);
            yPoints.add(collidingBox.minY);
            yPoints.add(collidingBox.maxY);
            zPoints.add(collidingBox.minZ);
            zPoints.add(collidingBox.maxZ);
            minX = Math.min(minX, collidingBox.minX);
            maxX = Math.max(maxX, collidingBox.maxX);
            minY = Math.min(minY, collidingBox.minY);
            maxY = Math.max(maxY, collidingBox.maxY);
            minZ = Math.min(minZ, collidingBox.minZ);
            maxZ = Math.max(maxZ, collidingBox.maxZ);
        }

        for (AxisAlignedBB box : boxes) {
            if (box.minX > minX && box.minX < maxX) {
                xPoints.add(box.minX);
            }
            if (box.maxX < maxX && box.maxX > minX) {
                xPoints.add(box.maxX);
            }
            if (box.minY > minY && box.minY < maxY) {
                yPoints.add(box.minY);
            }
            if (box.maxY < maxY && box.maxY > minY) {
                yPoints.add(box.maxY);
            }
            if (box.minZ > minZ && box.minZ < maxZ) {
                zPoints.add(box.minZ);
            }
            if (box.maxZ < maxZ && box.maxZ > minZ) {
                zPoints.add(box.maxZ);
            }
        }

        // Convert the point positions to lists:
        DoubleArrayList xList = new DoubleArrayList(xPoints);
        DoubleArrayList yList = new DoubleArrayList(yPoints);
        DoubleArrayList zList = new DoubleArrayList(zPoints);
        xList.sort(DoubleComparators.NATURAL_COMPARATOR);
        yList.sort(DoubleComparators.NATURAL_COMPARATOR);
        zList.sort(DoubleComparators.NATURAL_COMPARATOR);

        //Size is 1 smaller because we have n points and n-1 spaces between them
        int xSize = xList.size() - 1;
        int ySize = yList.size() - 1;
        int zSize = zList.size() - 1;
        if (xSize <= 0 || ySize <= 0 || zSize <= 0) {
            return Optional.empty();
        }

        BitSet voxelSet = new BitSet(xSize * ySize * zSize);
        initVoxelSet(voxelSet, collidingBoxes, boxes, xList, yList, zList, xSize, ySize, zSize);

        //Closest point: examine the corners of every filled cell, keeping the first point with the smallest
        // squared distance (deterministic x/y/z scan order, like vanilla's closestPointTo).
        double bestDistSq = Double.POSITIVE_INFINITY;
        Vec3d best = null;
        for (int x = 0; x < xSize; x++) {
            for (int y = 0; y < ySize; y++) {
                for (int z = 0; z < zSize; z++) {
                    if (!voxelSet.get(getIndex(x, y, z, ySize, zSize))) {
                        continue;
                    }
                    for (int xi = x; xi <= x + 1; xi++) {
                        for (int yi = y; yi <= y + 1; yi++) {
                            for (int zi = z; zi <= z + 1; zi++) {
                                double px = xList.getDouble(xi);
                                double py = yList.getDouble(yi);
                                double pz = zList.getDouble(zi);
                                double dx = px - target.x;
                                double dy = py - target.y;
                                double dz = pz - target.z;
                                double distSq = dx * dx + dy * dy + dz * dz;
                                if (distSq < bestDistSq) {
                                    bestDistSq = distSq;
                                    best = new Vec3d(px, py, pz);
                                }
                            }
                        }
                    }
                }
            }
        }
        return Optional.ofNullable(best);
    }

    private static void initVoxelSet(BitSet voxelSet, List<AxisAlignedBB> collidingBoxes, List<AxisAlignedBB> boxes, DoubleList xList, DoubleList yList, DoubleList zList, int xSize, int ySize, int zSize) {
        int xCount = xList.size();
        int yCount = yList.size();
        int zCount = zList.size();
        //Add all points inside the colliding boxes, remove all points in other boxes afterward
        for (AxisAlignedBB collidingBox : collidingBoxes) {
            int minX = indexOf(xList, collidingBox.minX, xCount);
            int maxX = indexOf(xList, collidingBox.maxX, xCount);
            int minY = indexOf(yList, collidingBox.minY, yCount);
            int maxY = indexOf(yList, collidingBox.maxY, yCount);
            int minZ = indexOf(zList, collidingBox.minZ, zCount);
            int maxZ = indexOf(zList, collidingBox.maxZ, zCount);
            for (int x = minX; x < maxX; x++) {
                for (int y = minY; y < maxY; y++) {
                    for (int z = minZ; z < maxZ; z++) {
                        voxelSet.set(getIndex(x, y, z, ySize, zSize), true);
                    }
                }
            }
        }
        BitSet remove = new BitSet(voxelSet.size());
        for (AxisAlignedBB box : boxes) {
            int minX = indexOfClamped(xList, box.minX, xSize);
            int maxX = indexOfClamped(xList, box.maxX, xSize);
            int minY = indexOfClamped(yList, box.minY, ySize);
            int maxY = indexOfClamped(yList, box.maxY, ySize);
            int minZ = indexOfClamped(zList, box.minZ, zSize);
            int maxZ = indexOfClamped(zList, box.maxZ, zSize);
            for (int x = minX; x < maxX; x++) {
                for (int y = minY; y < maxY; y++) {
                    for (int z = minZ; z < maxZ; z++) {
                        remove.set(getIndex(x, y, z, ySize, zSize));
                    }
                }
            }
        }
        voxelSet.andNot(remove);
    }

    private static int indexOf(DoubleList list, double value, int count) {
        for (int i = 0; i < count; i++) {
            if (list.getDouble(i) == value) {
                return i;
            }
        }
        return count - 1;
    }

    private static int indexOfClamped(DoubleList list, double value, int size) {
        for (int i = 0; i < list.size(); i++) {
            if (list.getDouble(i) == value) {
                return i;
            }
            if (list.getDouble(i) > value) {
                return Math.max(0, i - 1);
            }
        }
        return size;
    }

    private static int getIndex(int x, int y, int z, int sizeY, int sizeZ) {
        return (x * sizeY + y) * sizeZ + z;
    }
}
