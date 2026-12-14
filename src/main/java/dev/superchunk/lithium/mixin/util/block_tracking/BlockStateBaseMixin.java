package dev.superchunk.lithium.mixin.util.block_tracking;

import dev.superchunk.lithium.common.block.BlockStateFastCache;
import dev.superchunk.lithium.common.block.BlockStateFlagHolder;
import dev.superchunk.lithium.common.block.BlockStateFlags;
import dev.superchunk.lithium.common.block.TrackedBlockStatePredicate;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

import java.util.List;

@Mixin(value = BlockStateContainer.StateImplementation.class, priority = 1010)
public class BlockStateBaseMixin implements BlockStateFlagHolder, BlockStateFastCache {
    @Unique
    private int flags;

    @Unique
    private int superchunk$pathNodeType;

    // 0 = unknown, -1 = ineligible, 1 = NULL_AABB, 2 = box in colMin/Max
    @Unique
    private byte superchunk$collisionKind;

    @Unique
    private double superchunk$colMinX;

    @Unique
    private double superchunk$colMinY;

    @Unique
    private double superchunk$colMinZ;

    @Unique
    private double superchunk$colMaxX;

    @Unique
    private double superchunk$colMaxY;

    @Unique
    private double superchunk$colMaxZ;

    @Unique
    private int superchunk$lightFlags;

    @Override
    public void lithium$initializeFlags() {
        TrackedBlockStatePredicate.FULLY_INITIALIZED.set(true);

        int flags = 0;

        for (int i = 0; i < BlockStateFlags.FLAGS.length; i++) {
            //noinspection ConstantConditions
            if (BlockStateFlags.FLAGS[i].test((IBlockState) (Object) this)) {
                flags |= 1 << i;
            }
        }

        this.flags = flags;
    }

    @Override
    public int lithium$getAllFlags() {
        return this.flags;
    }

    @Override
    public int superchunk$getPathNodeType() {
        return this.superchunk$pathNodeType;
    }

    @Override
    public void superchunk$setPathNodeType(int packed) {
        this.superchunk$pathNodeType = packed;
    }

    @Override
    public int superchunk$serveCollision(BlockPos pos, AxisAlignedBB entityBox, List<AxisAlignedBB> collidingBoxes) {
        byte k = this.superchunk$collisionKind;
        if (k <= 0) {
            return k;
        }
        if (k == 1) {
            return 1;
        }
        int px = pos.getX();
        int py = pos.getY();
        int pz = pos.getZ();
        double minX = this.superchunk$colMinX + px;
        double minY = this.superchunk$colMinY + py;
        double minZ = this.superchunk$colMinZ + pz;
        double maxX = this.superchunk$colMaxX + px;
        double maxY = this.superchunk$colMaxY + py;
        double maxZ = this.superchunk$colMaxZ + pz;
        if (entityBox.intersects(minX, minY, minZ, maxX, maxY, maxZ)) {
            collidingBoxes.add(new AxisAlignedBB(minX, minY, minZ, maxX, maxY, maxZ));
        }
        return 1;
    }

    @Override
    public byte superchunk$getCollisionKind() {
        return this.superchunk$collisionKind;
    }

    @Override
    public void superchunk$setCollisionNone() {
        this.superchunk$collisionKind = 1;
    }

    @Override
    public void superchunk$setCollisionIneligible() {
        this.superchunk$collisionKind = -1;
    }

    @Override
    public void superchunk$setCollisionBox(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        this.superchunk$colMinX = minX;
        this.superchunk$colMinY = minY;
        this.superchunk$colMinZ = minZ;
        this.superchunk$colMaxX = maxX;
        this.superchunk$colMaxY = maxY;
        this.superchunk$colMaxZ = maxZ;
        this.superchunk$collisionKind = 2;
    }

    @Override
    public int superchunk$getLightFlags() {
        return this.superchunk$lightFlags;
    }

    @Override
    public void superchunk$setLightFlags(int packed) {
        this.superchunk$lightFlags = packed;
    }
}
