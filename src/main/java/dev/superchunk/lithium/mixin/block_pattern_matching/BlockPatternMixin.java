// q-superchunk-port-0289 (1.12.2 adaptation):
// Ported from upstream Lithium BlockPatternMixin (original 1.21 code in git commit 101c1eb).
// In 1.12.2, BlockPattern#match(World, BlockPos) computes
//   int i = Math.max(Math.max(this.palmLength, this.thumbLength), this.fingerLength);
// and scans every origin in [pos, pos.add(i - 1, i - 1, i - 1)] with all 24 orthogonal
// (finger, thumb) orientations. Injecting at HEAD with the shadowed dimensions avoids
// MixinExtras @Local and short-circuits before allocating the Guava LoadingCache when the
// bounding box cannot contain the required block count (e.g. 41 bedrock for DragonFightManager).
package dev.superchunk.lithium.mixin.block_pattern_matching;

import dev.superchunk.lithium.common.world.block_pattern_matching.BlockBox;
import dev.superchunk.lithium.common.world.block_pattern_matching.BlockPatternExtended;
import dev.superchunk.lithium.common.world.block_pattern_matching.BlockSearch;
import net.minecraft.block.Block;
import net.minecraft.block.state.pattern.BlockPattern;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockPattern.class)
public abstract class BlockPatternMixin implements BlockPatternExtended {

    @Shadow
    @Final
    private int fingerLength;

    @Shadow
    @Final
    private int thumbLength;

    @Shadow
    @Final
    private int palmLength;

    @Unique
    private Block requiredBlock;

    @Unique
    private int requiredBlockCount;

    @Inject(method = "match", at = @At("HEAD"), cancellable = true)
    private void countRequiredBlocksBeforeExpensiveSearch(
            World worldIn, BlockPos pos, CallbackInfoReturnable<BlockPattern.PatternHelper> cir) {
        if (this.requiredBlock != null && this.requiredBlock != Blocks.AIR && this.requiredBlockCount > 0) {
            int size = Math.max(Math.max(this.palmLength, this.thumbLength), this.fingerLength);
            BlockPos minCorner = pos.add(-size, -size, -size);
            BlockPos maxCorner = pos.add(2 * size - 1, 2 * size - 1, 2 * size - 1);

            BlockBox searchBox = new BlockBox(minCorner, maxCorner);
            if (!BlockSearch.hasAtLeast(worldIn, searchBox, this.requiredBlock, this.requiredBlockCount)) {
                cir.setReturnValue(null);
            }
        }
    }

    @Override
    public void lithium$setRequiredBlock(Block block, int count) {
        this.requiredBlock = block;
        this.requiredBlockCount = count;
    }
}
