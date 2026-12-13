package dev.superchunk.mixin.lithium;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.lithium.PathNodeTypeCache;
import net.minecraft.block.state.IBlockState;
import net.minecraft.pathfinding.PathNodeType;
import net.minecraft.pathfinding.WalkNodeProcessor;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Serves {@code WalkNodeProcessor.getPathNodeTypeRaw} from
 * {@link PathNodeTypeCache} (q-superchunk-port-0218, Lithium
 * {@code ai.pathing} original).
 *
 * <p>On a cache hit the vanilla evaluation is skipped entirely. On a miss
 * the vanilla body runs unchanged and its result is stored — but only for
 * blocks whose whole pathing hook chain is still vanilla-default (see
 * {@link PathNodeTypeCache}); blocks with custom hooks are never cached
 * and always take the vanilla path.
 */
@Mixin(WalkNodeProcessor.class)
public abstract class WalkNodeProcessorMixin {

    @Inject(method = "getPathNodeTypeRaw", at = @At("HEAD"), cancellable = true)
    private void superchunk$cachedPathNodeTypeRaw(IBlockAccess blockAccess, int x, int y, int z,
                                                  CallbackInfoReturnable<PathNodeType> cir) {
        if (!SuperChunkMod.config().lithiumAiPathing()) {
            return;
        }
        BlockPos.PooledMutableBlockPos pooled = BlockPos.PooledMutableBlockPos.retain();
        try {
            IBlockState state = blockAccess.getBlockState(pooled.setPos(x, y, z));
            PathNodeType cached = PathNodeTypeCache.lookup(state);
            if (cached != null) {
                cir.setReturnValue(cached);
            }
        } finally {
            pooled.release();
        }
    }

    @Inject(method = "getPathNodeTypeRaw", at = @At("RETURN"))
    private void superchunk$storePathNodeTypeRaw(IBlockAccess blockAccess, int x, int y, int z,
                                                 CallbackInfoReturnable<PathNodeType> cir) {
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
