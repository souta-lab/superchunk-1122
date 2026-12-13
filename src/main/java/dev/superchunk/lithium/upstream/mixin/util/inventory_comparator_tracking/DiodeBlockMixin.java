package dev.superchunk.lithium.upstream.mixin.util.inventory_comparator_tracking;

import dev.superchunk.lithium.upstream.common.block.entity.inventory_comparator_tracking.ComparatorTracking;
import net.minecraft.block.BlockRedstoneComparator;
import net.minecraft.block.BlockRedstoneDiode;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// 1.12.2 adaptation: Block.onPlace(state, level, pos, oldState, moved) does not exist;
// placement notification is onBlockAdded(world, pos, state) on BlockRedstoneDiode.
// The oldState != COMPARATOR guard from 1.21 is dropped (no old-state parameter in 1.12.2);
// onBlockAdded fires on placement, and only comparator diodes notify.
@Mixin(BlockRedstoneDiode.class)
public abstract class DiodeBlockMixin {

    @Inject(
            method = "onBlockAdded",
            at = @At("RETURN")
    )
    private void notifyOnBlockAdded(World world, BlockPos pos, IBlockState state, CallbackInfo ci) {
        if ((Object) this instanceof BlockRedstoneComparator) {
            ComparatorTracking.notifyNearbyBlockEntitiesAboutNewComparator(world, pos);
        }
    }
}
