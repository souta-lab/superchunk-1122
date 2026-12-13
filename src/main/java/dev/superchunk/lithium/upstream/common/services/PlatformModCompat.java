package dev.superchunk.lithium.upstream.common.services;

import net.minecraft.tileentity.TileEntityHopper;
import net.minecraft.block.state.IBlockState;

public interface PlatformModCompat {
    PlatformModCompat INSTANCE = Services.load(PlatformModCompat.class);

    boolean canHopperInteractWithApiBlockInventory(TileEntityHopper hopperBlockEntity, IBlockState hopperState, boolean extracting);
}
