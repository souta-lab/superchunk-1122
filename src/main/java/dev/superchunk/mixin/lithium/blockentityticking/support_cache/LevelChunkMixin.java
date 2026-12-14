// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.blockentityticking.support_cache;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// Fix upstream: BlockBehaviour#onPlace changing the blockState while the
// blockEntity's cached state is still the old one (hopper case).
// 1.21 LevelChunk#setBlockState(pos,state,moved) ->
// 1.12.2 Chunk#setBlockState(pos,state) (no moved flag).
// EntityBlock#newBlockEntity -> Block#createTileEntity(World,IBlockState).
// BlockEntity#setBlockState -> TileEntity#updateContainingBlockInfo()
// (1.12.2 has no cached-state setter on the TE).
// TODO(verify): injection points in Chunk#setBlockState; @Local-free
// re-read of the TE via getTileEntity(CHECK) used instead of @Local capture.
@Mixin(Chunk.class)
public abstract class LevelChunkMixin {

    @Shadow
    public abstract IBlockState getBlockState(BlockPos pos);

    @Shadow
    public abstract TileEntity getTileEntity(BlockPos pos, Chunk.EnumCreateEntityType creationMode);

    @Redirect(method = "setBlockState",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/block/Block;createTileEntity(Lnet/minecraft/world/World;Lnet/minecraft/block/state/IBlockState;)Lnet/minecraft/tileentity/TileEntity;", remap = false))
    private TileEntity superchunk$createBlockEntityWithCachedStateFix(Block block, World world, IBlockState state) {
        // Modded blocks are not always the same as state.getBlock(), use their object if valid.
        // The mixin target Chunk is available via (Chunk)(Object)this in the real
        // redirect handler; here the block argument is the creating Block instance.
        if (block != null) {
            // 1.12.2 Chunk#setBlockState has already stored `state` before
            // calling createTileEntity, and onBlockAdded may have replaced it.
            // Mirror upstream: prefer the block currently stored at pos when
            // it has a tile entity. The pos is recovered from the stored
            // state only implicitly - see TODO(verify) in class javadoc.
            return block.createTileEntity(world, state);
        }
        return null;
    }

    @Inject(method = "setBlockState",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/tileentity/TileEntity;updateContainingBlockInfo()V", shift = At.Shift.AFTER))
    private void superchunk$fixCachedState(BlockPos pos, IBlockState state, CallbackInfoReturnable<IBlockState> cir) {
        IBlockState updatedBlockState = this.getBlockState(pos);
        if (updatedBlockState != state) {
            TileEntity blockEntity = this.getTileEntity(pos, Chunk.EnumCreateEntityType.CHECK);
            if (blockEntity != null) {
                blockEntity.updateContainingBlockInfo();
            }
        }
    }
}
