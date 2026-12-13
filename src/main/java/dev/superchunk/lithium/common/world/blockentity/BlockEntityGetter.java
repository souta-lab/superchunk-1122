package dev.superchunk.lithium.common.world.blockentity;

import net.minecraft.util.math.BlockPos;
import net.minecraft.tileentity.TileEntity;

public interface BlockEntityGetter {
    TileEntity lithium$getLoadedExistingBlockEntity(BlockPos pos);
}
