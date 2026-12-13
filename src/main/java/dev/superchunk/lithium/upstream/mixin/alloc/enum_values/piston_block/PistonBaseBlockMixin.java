package dev.superchunk.lithium.upstream.mixin.alloc.enum_values.piston_block;

import dev.superchunk.lithium.upstream.common.util.DirectionConstants;
import net.minecraft.block.BlockPistonBase;
import net.minecraft.util.EnumFacing;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

// 1.12.2 MCP: PistonBaseBlock -> BlockPistonBase、Direction -> EnumFacing。
// 1.21 の getNeighborSignal は存在せず、EnumFacing.values() を呼ぶのは
// private な shouldBeExtended(World, BlockPos, EnumFacing) である。
@Mixin(BlockPistonBase.class)
public class PistonBaseBlockMixin {

    @Redirect(
            method = "shouldBeExtended",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/util/EnumFacing;values()[Lnet/minecraft/util/EnumFacing;"
            )
    )
    private EnumFacing[] removeAllocation() {
        return DirectionConstants.ALL;
    }
}
