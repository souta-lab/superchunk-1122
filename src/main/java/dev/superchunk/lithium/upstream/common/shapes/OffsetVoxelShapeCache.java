package dev.superchunk.lithium.upstream.common.shapes;

import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;

public interface OffsetVoxelShapeCache {
    AxisAlignedBB lithium$getOffsetSimplifiedShape(float offset, EnumFacing direction);

    void lithium$setShape(float offset, EnumFacing direction, AxisAlignedBB offsetShape);
}
