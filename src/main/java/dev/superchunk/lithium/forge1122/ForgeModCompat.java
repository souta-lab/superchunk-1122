package dev.superchunk.lithium.forge1122;

import dev.superchunk.lithium.upstream.common.services.PlatformModCompat;
import net.minecraft.block.BlockHopper;
import net.minecraft.block.state.IBlockState;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityHopper;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.items.CapabilityItemHandler;

/**
 * 1.12.2 / Cleanroom implementation of {@link PlatformModCompat}
 * (registered in {@code META-INF/services}).
 *
 * <p>Upstream's NeoForge implementation answers "does the block inventory the
 * hopper would interact with expose an item-handler capability (an API
 * inventory)". The 1.12.2 analogue of that capability is
 * {@link CapabilityItemHandler#ITEM_HANDLER_CAPABILITY} on the target
 * position's tile entity, queried from the side the hopper faces.
 */
public class ForgeModCompat implements PlatformModCompat {

    @Override
    public boolean canHopperInteractWithApiBlockInventory(TileEntityHopper hopperBlockEntity, IBlockState hopperState, boolean extracting) {
        World world = hopperBlockEntity.getWorld();
        if (world == null) {
            return false;
        }
        EnumFacing direction = extracting ? EnumFacing.UP : hopperState.getValue(BlockHopper.FACING);
        BlockPos targetPos = hopperBlockEntity.getPos().offset(direction);
        TileEntity target = world.getTileEntity(targetPos);
        if (target == null) {
            return false;
        }
        return target.hasCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, direction.getOpposite());
    }
}
