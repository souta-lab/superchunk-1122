package dev.superchunk.lithium.upstream.common.util.tuples;

import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;

import java.util.Objects;

//Y values use coordinates, not indices (y=0 -> chunkY=0)
//upper bounds are EXCLUSIVE
/**
 * 1.12.2 adaptation: was a record using {@code SectionPos}; plain final class with record-style accessors.
 */
public final class WorldSectionBox {
    private final World world;
    private final int chunkX1;
    private final int chunkY1;
    private final int chunkZ1;
    private final int chunkX2;
    private final int chunkY2;
    private final int chunkZ2;

    public WorldSectionBox(World world, int chunkX1, int chunkY1, int chunkZ1, int chunkX2, int chunkY2, int chunkZ2) {
        this.world = world;
        this.chunkX1 = chunkX1;
        this.chunkY1 = chunkY1;
        this.chunkZ1 = chunkZ1;
        this.chunkX2 = chunkX2;
        this.chunkY2 = chunkY2;
        this.chunkZ2 = chunkZ2;
    }

    public World world() {
        return this.world;
    }

    public int chunkX1() {
        return this.chunkX1;
    }

    public int chunkY1() {
        return this.chunkY1;
    }

    public int chunkZ1() {
        return this.chunkZ1;
    }

    public int chunkX2() {
        return this.chunkX2;
    }

    public int chunkY2() {
        return this.chunkY2;
    }

    public int chunkZ2() {
        return this.chunkZ2;
    }

    private static int posToSectionCoord(double pos) {
        return MathHelper.floor(pos) >> 4;
    }

    private static int blockToSectionCoord(int blockCoord) {
        return blockCoord >> 4;
    }

    public static WorldSectionBox entityAccessBox(World world, AxisAlignedBB box) {
        int minX = posToSectionCoord(box.minX - 2.0D);
        int minY = posToSectionCoord(box.minY - 4.0D);
        int minZ = posToSectionCoord(box.minZ - 2.0D);
        int maxX = posToSectionCoord(box.maxX + 2.0D) + 1;
        int maxY = posToSectionCoord(box.maxY) + 1;
        int maxZ = posToSectionCoord(box.maxZ + 2.0D) + 1;
        return new WorldSectionBox(world, minX, minY, minZ, maxX, maxY, maxZ);
    }

    //Relevant block box: Entity hitbox expanded to all blocks it touches. Then expand the resulting box by 1 block in each direction.
    //Include all chunk sections that contain blocks inside the expanded box.
    public static WorldSectionBox relevantExpandedBlocksBox(World world, AxisAlignedBB box) {
        int minX = blockToSectionCoord(MathHelper.floor(box.minX) - 1);
        int minY = blockToSectionCoord(MathHelper.floor(box.minY) - 1);
        int minZ = blockToSectionCoord(MathHelper.floor(box.minZ) - 1);
        int maxX = blockToSectionCoord(MathHelper.floor(box.maxX) + 1) + 1;
        int maxY = blockToSectionCoord(MathHelper.floor(box.maxY) + 1) + 1;
        int maxZ = blockToSectionCoord(MathHelper.floor(box.maxZ) + 1) + 1;
        return new WorldSectionBox(world, minX, minY, minZ, maxX, maxY, maxZ);
    }

    //Like relevant blocks, but not expanded, because fluids never exceed the 1x1x1 volume of a block
    public static WorldSectionBox relevantFluidBox(World world, AxisAlignedBB box) {
        int minX = blockToSectionCoord(MathHelper.floor(box.minX));
        int minY = blockToSectionCoord(MathHelper.floor(box.minY));
        int minZ = blockToSectionCoord(MathHelper.floor(box.minZ));
        int maxX = blockToSectionCoord(MathHelper.floor(box.maxX)) + 1;
        int maxY = blockToSectionCoord(MathHelper.floor(box.maxY)) + 1;
        int maxZ = blockToSectionCoord(MathHelper.floor(box.maxZ)) + 1;
        return new WorldSectionBox(world, minX, minY, minZ, maxX, maxY, maxZ);
    }

    public int numSections() {
        return (this.chunkX2 - this.chunkX1) * (this.chunkY2 - this.chunkY1) * (this.chunkZ2 - this.chunkZ1);
    }

    public boolean matchesRelevantBlocksBox(AxisAlignedBB box) {
        return blockToSectionCoord(MathHelper.floor(box.minX) - 1) == this.chunkX1 &&
                blockToSectionCoord(MathHelper.floor(box.minY) - 1) == this.chunkY1 &&
                blockToSectionCoord(MathHelper.floor(box.minZ) - 1) == this.chunkZ1 &&
                blockToSectionCoord(MathHelper.ceil(box.maxX) + 1) + 1 == this.chunkX2 &&
                blockToSectionCoord(MathHelper.ceil(box.maxY) + 1) + 1 == this.chunkY2 &&
                blockToSectionCoord(MathHelper.ceil(box.maxZ) + 1) + 1 == this.chunkZ2;
    }

    @Override
    public boolean equals(Object obj) {
        if (obj == this) {
            return true;
        }
        if (obj == null || obj.getClass() != this.getClass()) {
            return false;
        }
        WorldSectionBox that = (WorldSectionBox) obj;
        return this.world == that.world && this.chunkX1 == that.chunkX1 && this.chunkY1 == that.chunkY1
                && this.chunkZ1 == that.chunkZ1 && this.chunkX2 == that.chunkX2 && this.chunkY2 == that.chunkY2
                && this.chunkZ2 == that.chunkZ2;
    }

    @Override
    public int hashCode() {
        return Objects.hash(System.identityHashCode(this.world), this.chunkX1, this.chunkY1, this.chunkZ1,
                this.chunkX2, this.chunkY2, this.chunkZ2);
    }

    @Override
    public String toString() {
        return "WorldSectionBox[world=" + this.world + ", chunkX1=" + this.chunkX1 + ", chunkY1=" + this.chunkY1
                + ", chunkZ1=" + this.chunkZ1 + ", chunkX2=" + this.chunkX2 + ", chunkY2=" + this.chunkY2
                + ", chunkZ2=" + this.chunkZ2 + ']';
    }
}
