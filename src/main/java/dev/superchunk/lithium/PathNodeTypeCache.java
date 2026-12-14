package dev.superchunk.lithium;

import dev.superchunk.lithium.common.block.BlockStateFastCache;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityLiving;
import net.minecraft.pathfinding.PathNodeType;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;

import java.util.concurrent.ConcurrentHashMap;

public final class PathNodeTypeCache {

    private PathNodeTypeCache() {
    }

    // Per state: 0 = unknown, -1 = ineligible (never cache), > 0 = PathNodeType ordinal + 1.
    private static volatile int[] cache = new int[4096];
    public static final int INELIGIBLE = -1;
    private static final PathNodeType[] VALUES = PathNodeType.values();
    private static final ConcurrentHashMap<Class<?>, Boolean> ELIGIBILITY = new ConcurrentHashMap<>();

    /** Cached raw path node type for the state, or null on a miss / ineligible block. */
    public static PathNodeType lookup(IBlockState state) {
        if (state instanceof BlockStateFastCache) {
            int packed = ((BlockStateFastCache) state).superchunk$getPathNodeType();
            return packed > 0 ? VALUES[packed - 1] : null;
        }
        int id = Block.getStateId(state);
        int[] snapshot = cache;
        if (id < 0 || id >= snapshot.length) {
            return null;
        }
        int packed = snapshot[id];
        if (packed > 0) {
            return VALUES[packed - 1];
        }
        return null;
    }

    /** Records a vanilla-computed result for the state, if the block is cacheable. */
    public static void store(IBlockState state, PathNodeType type) {
        if (state instanceof BlockStateFastCache) {
            BlockStateFastCache fast = (BlockStateFastCache) state;
            if (fast.superchunk$getPathNodeType() != 0) {
                return;
            }
            if (!isCacheable(state.getBlock())) {
                fast.superchunk$setPathNodeType(INELIGIBLE);
                return;
            }
            if (type != null) {
                fast.superchunk$setPathNodeType(type.ordinal() + 1);
            }
            return;
        }
        int id = Block.getStateId(state);
        if (id < 0) {
            return;
        }
        int[] snapshot = cache;
        if (id < snapshot.length && snapshot[id] != 0) {
            return;
        }
        if (!isCacheable(state.getBlock())) {
            if (id >= snapshot.length) {
                snapshot = grow(id);
            }
            snapshot[id] = INELIGIBLE;
            return;
        }
        if (type == null) {
            return;
        }
        if (id >= snapshot.length) {
            snapshot = grow(id);
        }
        snapshot[id] = type.ordinal() + 1;
    }

    /** True when the block's whole pathing hook chain is still vanilla-default. */
    public static boolean isCacheable(Block block) {
        return ELIGIBILITY.computeIfAbsent(block.getClass(), PathNodeTypeCache::computeEligibility);
    }

    private static boolean computeEligibility(Class<?> blockClass) {
        return StateFlagCache.declaresBase(Block.class, blockClass, "getAiPathNodeType",
                IBlockState.class, IBlockAccess.class, BlockPos.class, EntityLiving.class)
                && StateFlagCache.declaresBase(Block.class, blockClass, "getAiPathNodeType",
                IBlockState.class, IBlockAccess.class, BlockPos.class)
                && StateFlagCache.declaresBase(Block.class, blockClass, "isBurning",
                IBlockAccess.class, BlockPos.class);
    }

    private static synchronized int[] grow(int id) {
        int[] snapshot = cache;
        if (id < snapshot.length) {
            return snapshot;
        }
        int length = snapshot.length;
        while (id >= length) {
            length *= 2;
        }
        int[] bigger = new int[length];
        System.arraycopy(snapshot, 0, bigger, 0, snapshot.length);
        cache = bigger;
        return bigger;
    }

    /** Test hook: drops all cached values and eligibility verdicts. */
    static void clearForTests() {
        cache = new int[4096];
        ELIGIBILITY.clear();
    }
}
