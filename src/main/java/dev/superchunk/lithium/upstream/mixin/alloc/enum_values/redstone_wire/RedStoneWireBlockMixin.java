package dev.superchunk.lithium.upstream.mixin.alloc.enum_values.redstone_wire;

import dev.superchunk.lithium.upstream.common.util.DirectionConstants;
import net.minecraft.block.BlockRedstoneWire;
import net.minecraft.util.EnumFacing;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

// 1.12.2 MCP: RedStoneWireBlock -> BlockRedstoneWire、Direction -> EnumFacing。
// 1.21 の updatePowerStrength / checkCornerChangeAt は存在せず、
// EnumFacing.values() を呼ぶのは calculateCurrentChanges (1箇所) と
// notifyWireNeighborsOfStateChange / breakBlock (各1箇所) である。
@Mixin(BlockRedstoneWire.class)
public class RedStoneWireBlockMixin {

    @Redirect(
            method = "calculateCurrentChanges",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/util/EnumFacing;values()[Lnet/minecraft/util/EnumFacing;")
    )
    private EnumFacing[] removeAllocation1() {
        return DirectionConstants.ALL;
    }

    @Redirect(
            method = "notifyWireNeighborsOfStateChange",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/util/EnumFacing;values()[Lnet/minecraft/util/EnumFacing;")
    )
    private EnumFacing[] removeAllocation2() {
        return DirectionConstants.ALL;
    }

    @Redirect(
            method = "breakBlock",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/util/EnumFacing;values()[Lnet/minecraft/util/EnumFacing;")
    )
    private EnumFacing[] removeAllocation3() {
        return DirectionConstants.ALL;
    }
}
