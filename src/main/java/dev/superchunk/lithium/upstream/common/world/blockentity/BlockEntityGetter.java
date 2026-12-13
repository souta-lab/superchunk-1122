package dev.superchunk.lithium.upstream.common.world.blockentity;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;

public interface BlockEntityGetter {
    BlockEntity lithium$getLoadedExistingBlockEntity(BlockPos pos);
}
