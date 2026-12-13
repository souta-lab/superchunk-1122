package dev.superchunk.mixin.lithium;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.lithium.CollisionShapeCache;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Serves {@code Block#addCollisionBoxToList} from
 * {@link CollisionShapeCache} (q-superchunk-port-0241, Lithium
 * {@code shapes} original for 1.12.2).
 *
 * <p>On a cache hit the vanilla evaluation is skipped entirely. On a
 * miss the vanilla body runs unchanged and its result is stored — but
 * only for blocks whose collision entry points are still vanilla-default
 * (see {@link CollisionShapeCache}); blocks with custom collision hooks
 * are never cached and always take the vanilla path. Stands down as a
 * whole when LoliASM is present (see {@code SuperChunkMixinPlugin}):
 * compatibility takes priority over the feature.
 */
@Mixin(Block.class)
public abstract class BlockCollisionShapeMixin {

    @Inject(method = "addCollisionBoxToList", at = @At("HEAD"), cancellable = true)
    private void superchunk$cachedCollisionBox(IBlockState state, World worldIn, BlockPos pos,
                                               AxisAlignedBB entityBox, List<AxisAlignedBB> collidingBoxes,
                                               @Nullable Entity entityIn, boolean isActualState,
                                               CallbackInfo ci) {
        if (!SuperChunkMod.config().lithiumShapes()) {
            return;
        }
        if (CollisionShapeCache.serve(state, pos, entityBox, collidingBoxes)) {
            ci.cancel();
        }
    }

    @Inject(method = "addCollisionBoxToList", at = @At("RETURN"))
    private void superchunk$storeCollisionBox(IBlockState state, World worldIn, BlockPos pos,
                                              AxisAlignedBB entityBox, List<AxisAlignedBB> collidingBoxes,
                                              @Nullable Entity entityIn, boolean isActualState,
                                              CallbackInfo ci) {
        if (!SuperChunkMod.config().lithiumShapes()) {
            return;
        }
        CollisionShapeCache.store(state, worldIn, pos);
    }
}
