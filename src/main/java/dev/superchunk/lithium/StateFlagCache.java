package dev.superchunk.lithium;

import dev.superchunk.lithium.common.block.BlockStateFastCache;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;

import java.lang.reflect.Method;
import java.util.concurrent.ConcurrentHashMap;

public final class StateFlagCache {

    private StateFlagCache() {
    }

    private static volatile int[] cache = new int[4096];
    private static final int INELIGIBLE = -1;
    private static final ConcurrentHashMap<Class<?>, Boolean> ELIGIBILITY = new ConcurrentHashMap<>();

    /**
     * The light flags already resolved onto this state, without consulting
     * the eligibility map: {@code > 0} is a packed value as produced by
     * {@link #lookup}, {@code < 0} is the ineligible marker stored after a
     * failed eligibility check, and {@code 0} means the state has not been
     * resolved yet (or carries no fast cache). Callers on hot paths must
     * check this before {@link #isCacheable}: eligibility is a per-class
     * constant, but resolving it costs a ConcurrentHashMap lookup, so it
     * may only be paid once per state, not once per query.
     */
    public static int packedFlags(IBlockState state) {
        if (state instanceof BlockStateFastCache) {
            return ((BlockStateFastCache) state).superchunk$getLightFlags();
        }
        return 0;
    }

    public static int opacity(IBlockAccess world, IBlockState state, BlockPos pos) {
        int packed = lookup(state);
        if (packed > 0) {
            return (packed - 1) & 0xFF;
        }
        return state.getBlock().getLightOpacity(state, world, pos);
    }

    public static int emission(IBlockAccess world, IBlockState state, BlockPos pos) {
        int packed = lookup(state);
        if (packed > 0) {
            return ((packed - 1) >> 8) & 0xF;
        }
        return state.getBlock().getLightValue(state, world, pos);
    }

    private static int lookup(IBlockState state) {
        if (state instanceof BlockStateFastCache) {
            BlockStateFastCache fast = (BlockStateFastCache) state;
            int packed = fast.superchunk$getLightFlags();
            if (packed != 0) {
                return packed;
            }
            if (!isCacheable(state.getBlock())) {
                fast.superchunk$setLightFlags(INELIGIBLE);
                return INELIGIBLE;
            }
            int opacity = Math.min(255, Math.max(0, state.getLightOpacity()));
            int emission = Math.min(15, Math.max(0, state.getLightValue()));
            packed = 1 + opacity + (emission << 8);
            fast.superchunk$setLightFlags(packed);
            return packed;
        }
        if (!isCacheable(state.getBlock())) {
            return 0;
        }
        int id = Block.getStateId(state);
        int[] snapshot = cache;
        if (id < 0) {
            return 0;
        }
        if (id >= snapshot.length) {
            snapshot = grow(id);
        }
        int packed = snapshot[id];
        if (packed == 0) {
            int opacity = Math.min(255, Math.max(0, state.getLightOpacity()));
            int emission = Math.min(15, Math.max(0, state.getLightValue()));
            packed = 1 + opacity + (emission << 8);
            snapshot[id] = packed;
        }
        return packed;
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

    public static boolean isCacheable(Block block) {
        return ELIGIBILITY.computeIfAbsent(block.getClass(), StateFlagCache::computeEligibility);
    }

    private static boolean computeEligibility(Class<?> blockClass) {
        return declaresBase(Block.class, blockClass, "getLightOpacity",
                IBlockState.class, IBlockAccess.class, BlockPos.class)
                && declaresBase(Block.class, blockClass, "getLightValue",
                IBlockState.class, IBlockAccess.class, BlockPos.class);
    }

    static boolean declaresBase(Class<?> base, Class<?> type, String name, Class<?>... params) {
        try {
            Method method = type.getMethod(name, params);
            return method.getDeclaringClass() == base;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    static void clearForTests() {
        cache = new int[4096];
        ELIGIBILITY.clear();
    }
}
