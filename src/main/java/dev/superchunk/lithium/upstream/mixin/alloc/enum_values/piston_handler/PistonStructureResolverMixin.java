package dev.superchunk.lithium.upstream.mixin.alloc.enum_values.piston_handler;

import dev.superchunk.lithium.upstream.common.util.DirectionConstants;
import net.minecraft.block.state.BlockPistonStructureHelper;
import net.minecraft.util.EnumFacing;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

// 1.12.2 MCP: PistonStructureResolver -> BlockPistonStructureHelper、
// Direction -> EnumFacing。addBranchingBlocks(BlockPos)Z は同名で存在する。
@Mixin(BlockPistonStructureHelper.class)
public class PistonStructureResolverMixin {

    @Redirect(
            method = "addBranchingBlocks(Lnet/minecraft/util/math/BlockPos;)Z",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/util/EnumFacing;values()[Lnet/minecraft/util/EnumFacing;"
            )
    )
    private EnumFacing[] removeAllocation() {
        return DirectionConstants.ALL;
    }
}
