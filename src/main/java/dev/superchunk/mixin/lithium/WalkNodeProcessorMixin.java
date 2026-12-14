package dev.superchunk.mixin.lithium;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.lithium.PathNodeTypeCache;
import dev.superchunk.lithium.common.block.BlockStateFastCache;
import net.minecraft.block.state.IBlockState;
import net.minecraft.pathfinding.PathNodeType;
import net.minecraft.pathfinding.WalkNodeProcessor;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(WalkNodeProcessor.class)
public abstract class WalkNodeProcessorMixin {

    @Unique
    private boolean superchunk$skipStore;

    @Inject(method = "getPathNodeTypeRaw", at = @At("HEAD"), cancellable = true)
    private void superchunk$cachedPathNodeTypeRaw(IBlockAccess blockAccess, int x, int y, int z,
                                                  CallbackInfoReturnable<PathNodeType> cir) {
        this.superchunk$skipStore = false;
        if (!SuperChunkMod.config().lithiumAiPathing()) {
            this.superchunk$skipStore = true;
            return;
        }
        BlockPos.PooledMutableBlockPos pooled = BlockPos.PooledMutableBlockPos.retain();
        try {
            IBlockState state = blockAccess.getBlockState(pooled.setPos(x, y, z));
            PathNodeType cached = PathNodeTypeCache.lookup(state);
            if (cached != null) {
                cir.setReturnValue(cached);
                return;
            }
            if (state instanceof BlockStateFastCache && ((BlockStateFastCache) state).superchunk$getPathNodeType() == PathNodeTypeCache.INELIGIBLE) {
                this.superchunk$skipStore = true;
            }
        } finally {
            pooled.release();
        }
    }

    @Inject(method = "getPathNodeTypeRaw", at = @At("RETURN"))
    private void superchunk$storePathNodeTypeRaw(IBlockAccess blockAccess, int x, int y, int z,
                                                 CallbackInfoReturnable<PathNodeType> cir) {
        if (this.superchunk$skipStore) {
            this.superchunk$skipStore = false;
            return;
        }
        if (!SuperChunkMod.config().lithiumAiPathing()) {
            return;
        }
        BlockPos.PooledMutableBlockPos pooled = BlockPos.PooledMutableBlockPos.retain();
        try {
            IBlockState state = blockAccess.getBlockState(pooled.setPos(x, y, z));
            PathNodeTypeCache.store(state, cir.getReturnValue());
        } finally {
            pooled.release();
        }
    }
}
