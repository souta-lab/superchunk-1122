package dev.superchunk.mixin.lithium;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.lithium.FluidFlowSearch;
import net.minecraft.block.BlockDynamicLiquid;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.EnumSet;
import java.util.Set;

/**
 * Lithium {@code block.fluid.flow} adapted to 1.12.2 (q-superchunk-port-0272
 * re-review, 2026-12-13). The earlier N/A verdict rested on the absence of
 * the modern {@code FlowingFluid}/{@code FluidState} classes, but the
 * optimised computation itself exists verbatim in 1.12.2:
 * {@code BlockDynamicLiquid.getPossibleFlowDirections} runs a recursive,
 * cache-free slope search per flow tick. This mixin replaces it with
 * {@link FluidFlowSearch}'s level-synchronous BFS over a two-layer diamond
 * cache of block states (the spreading level and the level below, which
 * the hole test reads), mirroring upstream's state-cache + BFS structure.
 *
 * <p>Predicates are transcribed from the vanilla source, including the
 * evaluation order (blocked test first, {@code LEVEL} read only when the
 * material matches) and the {@code getSlopeFindDistance} shadow, so modded
 * liquids that change the slope distance keep their behaviour.
 */
@Mixin(BlockDynamicLiquid.class)
public abstract class BlockDynamicLiquidFlowMixin {

    @Shadow
    private boolean isBlocked(World worldIn, BlockPos pos, IBlockState state) {
        throw new AssertionError();
    }

    @Shadow
    private int getSlopeFindDistance(World worldIn) {
        throw new AssertionError();
    }

    @Inject(method = "getPossibleFlowDirections", at = @At("HEAD"), cancellable = true)
    private void superchunk$fastFlowDirections(World worldIn, BlockPos pos,
                                               CallbackInfoReturnable<Set<EnumFacing>> cir) {
        if (!SuperChunkMod.config().lithiumFluidFlow()) {
            return;
        }
        int slopeFind = this.getSlopeFindDistance(worldIn);
        int radius = slopeFind + 1;
        int size = FluidFlowSearch.cellCount(radius);
        IBlockState[] levelStates = new IBlockState[size];
        IBlockState[] belowStates = new IBlockState[size];
        Material liquidMaterial = worldIn.getBlockState(pos).getMaterial();
        BlockPos.PooledMutableBlockPos pooled = BlockPos.PooledMutableBlockPos.retain();
        try {
            FluidFlowSearch.CellAccess access = new FluidFlowSearch.CellAccess() {
                @Override
                public boolean passable(int dx, int dz) {
                    IBlockState state = stateAt(levelStates, worldIn, pooled, pos, dx, dz, 0, radius);
                    if (isBlocked(worldIn, pooled, state)) {
                        return false;
                    }
                    Material mat = state.getMaterial();
                    return mat != liquidMaterial || state.getValue(BlockLiquid.LEVEL) > 0;
                }

                @Override
                public boolean hole(int dx, int dz) {
                    IBlockState below = stateAt(belowStates, worldIn, pooled, pos, dx, dz, -1, radius);
                    return !isBlocked(worldIn, pooled, below);
                }
            };
            int mask = FluidFlowSearch.computeFlowDirectionMask(access, slopeFind);
            if (mask == 0) {
                cir.setReturnValue(EnumSet.noneOf(EnumFacing.class));
                return;
            }
            Set<EnumFacing> result = EnumSet.noneOf(EnumFacing.class);
            int i = 0;
            for (EnumFacing facing : EnumFacing.Plane.HORIZONTAL) {
                if ((mask & (1 << i)) != 0) {
                    result.add(facing);
                }
                i++;
            }
            cir.setReturnValue(result);
        } finally {
            pooled.release();
        }
    }

    private static IBlockState stateAt(IBlockState[] cache, World world, BlockPos.PooledMutableBlockPos pooled,
                                       BlockPos origin, int dx, int dz, int dy, int radius) {
        int idx = FluidFlowSearch.index(dx, dz, radius);
        IBlockState state = cache[idx];
        if (state == null) {
            pooled.setPos(origin.getX() + dx, origin.getY() + dy, origin.getZ() + dz);
            state = world.getBlockState(pooled);
            cache[idx] = state;
        } else {
            // Keep the pooled cursor on the requested cell: isBlocked takes
            // the position, and callers read it right after this call.
            pooled.setPos(origin.getX() + dx, origin.getY() + dy, origin.getZ() + dz);
        }
        return state;
    }
}
