package dev.superchunk.lithium.upstream.common.shapes;

import net.minecraft.util.EnumFacing;

/**
 * 1.12.2 adaptation: standalone cuboid voxel-range descriptor (was an extension of 1.21's
 * {@code DiscreteVoxelShape}, which has no 1.12.2 equivalent). Only the cuboid range queries used by
 * {@link VoxelShapeAlignedCuboid} are retained.
 */
public class CuboidVoxelSet {
    private final int minX, minY, minZ, maxX, maxY, maxZ;

    protected CuboidVoxelSet(int xSize, int ySize, int zSize, double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        this.minX = (int) Math.round(minX * xSize);
        this.maxX = (int) Math.round(maxX * xSize);
        this.minY = (int) Math.round(minY * ySize);
        this.maxY = (int) Math.round(maxY * ySize);
        this.minZ = (int) Math.round(minZ * zSize);
        this.maxZ = (int) Math.round(maxZ * zSize);
    }

    public boolean isFull(int x, int y, int z) {
        return x >= this.minX && x < this.maxX &&
                y >= this.minY && y < this.maxY &&
                z >= this.minZ && z < this.maxZ;
    }

    public void fill(int x, int y, int z) {
        throw new UnsupportedOperationException();
    }

    public int firstFull(EnumFacing.Axis axis) {
        return (axis == net.minecraft.util.EnumFacing.Axis.X ? this.minX : axis == net.minecraft.util.EnumFacing.Axis.Y ? this.minY : this.minZ);
    }

    public int lastFull(EnumFacing.Axis axis) {
        return (axis == net.minecraft.util.EnumFacing.Axis.X ? this.maxX : axis == net.minecraft.util.EnumFacing.Axis.Y ? this.maxY : this.maxZ);
    }

    public boolean isEmpty() {
        return this.minX >= this.maxX || this.minY >= this.maxY || this.minZ >= this.maxZ;
    }
}
