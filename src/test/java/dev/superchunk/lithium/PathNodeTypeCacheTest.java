package dev.superchunk.lithium;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityLiving;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.pathfinding.PathNodeType;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PathNodeTypeCacheTest {

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    /** Block that overrides the 4-arg pathing hook: must never be cached. */
    static final class CustomPathingBlock extends Block {
        CustomPathingBlock() {
            super(Material.ROCK);
        }

        @Override
        public PathNodeType getAiPathNodeType(IBlockState state, IBlockAccess world, BlockPos pos,
                                              EntityLiving entity) {
            return PathNodeType.WATER;
        }
    }

    /**
     * Block that overrides only isPassable (the fence/door shape):
     * getPathNodeTypeRaw never consults isPassable, so this block stays
     * cacheable and its raw result is state-local.
     */
    static final class CustomPassableBlock extends Block {
        CustomPassableBlock() {
            super(Material.ROCK);
        }

        @Override
        public boolean isPassable(IBlockAccess world, BlockPos pos) {
            return true;
        }
    }

    @Test
    void vanillaBlocksAreCacheable() {
        assertTrue(PathNodeTypeCache.isCacheable(Blocks.STONE));
        assertTrue(PathNodeTypeCache.isCacheable(Blocks.OAK_FENCE));
        assertTrue(PathNodeTypeCache.isCacheable(Blocks.OAK_DOOR));
    }

    @Test
    void storeLookupRoundTrips() {
        PathNodeTypeCache.clearForTests();
        IBlockState stone = Blocks.STONE.getDefaultState();
        assertNull(PathNodeTypeCache.lookup(stone));
        PathNodeTypeCache.store(stone, PathNodeType.BLOCKED);
        assertEquals(PathNodeType.BLOCKED, PathNodeTypeCache.lookup(stone));

        IBlockState fence = Blocks.OAK_FENCE.getDefaultState();
        assertNull(PathNodeTypeCache.lookup(fence));
        PathNodeTypeCache.store(fence, PathNodeType.FENCE);
        assertEquals(PathNodeType.FENCE, PathNodeTypeCache.lookup(fence));
        // Neighbouring states stay independent.
        assertEquals(PathNodeType.BLOCKED, PathNodeTypeCache.lookup(stone));
    }

    @Test
    void hookOverridingBlocksAreExcluded() {
        PathNodeTypeCache.clearForTests();
        Block pathing = new CustomPathingBlock();
        assertFalse(PathNodeTypeCache.isCacheable(pathing));
        IBlockState state = pathing.getDefaultState();
        PathNodeTypeCache.store(state, PathNodeType.WATER);
        assertNull(PathNodeTypeCache.lookup(state));

        Block passable = new CustomPassableBlock();
        assertTrue(PathNodeTypeCache.isCacheable(passable));
    }
}
