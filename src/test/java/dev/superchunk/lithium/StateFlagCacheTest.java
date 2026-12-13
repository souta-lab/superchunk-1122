package dev.superchunk.lithium;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StateFlagCacheTest {

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    /** Block that overrides the position-aware opacity hook: must never be cached. */
    static final class PositionOpacityBlock extends Block {
        PositionOpacityBlock() {
            super(Material.ROCK);
        }

        @Override
        public int getLightOpacity(IBlockState state, IBlockAccess world, BlockPos pos) {
            return 7;
        }
    }

    @Test
    void vanillaBlocksAreCacheable() {
        assertTrue(StateFlagCache.isCacheable(Blocks.STONE));
        assertTrue(StateFlagCache.isCacheable(Blocks.TORCH));
        assertTrue(StateFlagCache.isCacheable(Blocks.GLASS));
    }

    @Test
    void cachedValuesMatchStateValues() {
        StateFlagCache.clearForTests();
        IBlockState stone = Blocks.STONE.getDefaultState();
        assertEquals(stone.getLightOpacity(), StateFlagCache.opacity(null, stone, null));
        assertEquals(stone.getLightValue(), StateFlagCache.emission(null, stone, null));

        IBlockState torch = Blocks.TORCH.getDefaultState();
        assertEquals(14, StateFlagCache.emission(null, torch, null));
        // Second read comes from the cache and must agree.
        assertEquals(14, StateFlagCache.emission(null, torch, null));
        assertEquals(torch.getLightOpacity(), StateFlagCache.opacity(null, torch, null));
    }

    @Test
    void overridingBlockIsExcludedAndServedByHook() {
        Block block = new PositionOpacityBlock();
        assertFalse(StateFlagCache.isCacheable(block));
        IBlockState state = block.getDefaultState();
        // The hook's position-aware answer (7) is served directly, never the
        // state-only value and never a cached entry.
        assertEquals(7, StateFlagCache.opacity(null, state, null));
        assertEquals(7, StateFlagCache.opacity(null, state, null));
    }
}
