package dev.superchunk.lithium.upstream.mixin.util.block_tracking;

import dev.superchunk.lithium.upstream.common.block.BlockStateFlagHolder;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Bootstrap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Bootstrap.class, priority = 1010)
public class BootstrapMixin {
    @Inject(
            method = "register",
            at = @At("RETURN")
    )
    private static void afterBootstrap(CallbackInfo ci) {
        for (Object entry : Block.REGISTRY) {
            Block block = (Block) entry;
            for (IBlockState blockState : block.getBlockState().getValidStates()) {
                ((BlockStateFlagHolder) blockState).lithium$initializeFlags();
            }
        }
    }
}
