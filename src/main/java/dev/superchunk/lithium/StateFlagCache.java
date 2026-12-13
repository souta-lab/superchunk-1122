package dev.superchunk.lithium;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;

import java.lang.reflect.Method;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-state cache of light opacity and light emission — the 1.12.2
 * original corresponding to Lithium's {@code block.state_flags} family
 * (q-superchunk-port-0218).
 *
 * <p>Vanilla's light code calls the Forge hooks
 * {@code Block#getLightOpacity(IBlockState, IBlockAccess, BlockPos)} and
 * {@code Block#getLightValue(IBlockState, IBlockAccess, BlockPos)} for
 * every cell of every light update. In vanilla both hooks delegate to the
 * state-only values ({@code state.getLightOpacity()} /
 * {@code state.getLightValue()}), so for any block that does not override
 * the position-aware hooks the answer is a pure function of the block
 * state and can be cached by state id.
 *
 * <p>Eligibility is checked reflectively, once per block class: a block is
 * cacheable only while both position-aware hooks are still declared by
 * {@link Block} itself. A block (or mod) that overrides either hook is
 * always served by a direct hook call, so position- or world-dependent
 * lighting semantics can never be frozen into the cache. This is the
 * feature-level stand-down: whoever owns the semantics keeps them.
 */
public final class StateFlagCache {

    private StateFlagCache() {
    }

    // Packed per state id: 0 = unknown, otherwise
    // 1 + opacity + (emission << 8). Opacity keeps the hook's own scale
    // (Block's lightOpacity field: 0 for air, 255 for fully opaque — NOT
    // clamped to 15, so cached answers stay bit-exact with the hook);
    // emission is 0-15. Out-of-range hook values are clamped to those
    // documented field ranges when packed.
    private static volatile int[] cache = new int[4096];
    private static final ConcurrentHashMap<Class<?>, Boolean> ELIGIBILITY = new ConcurrentHashMap<>();

    /** Light opacity on the hook's own scale (0..255), via cache when eligible. */
    public static int opacity(IBlockAccess world, IBlockState state, BlockPos pos) {
        int packed = lookup(state);
        if (packed != 0) {
            return (packed - 1) & 0xFF;
        }
        return state.getBlock().getLightOpacity(state, world, pos);
    }

    /** Light emission (0-15) for the state, via cache when eligible. */
    public static int emission(IBlockAccess world, IBlockState state, BlockPos pos) {
        int packed = lookup(state);
        if (packed != 0) {
            return ((packed - 1) >> 8) & 0xF;
        }
        return state.getBlock().getLightValue(state, world, pos);
    }

    private static int lookup(IBlockState state) {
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
            // State-only values: identical to the position-aware hooks for
            // eligible blocks, by the eligibility contract above.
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

    /** True when neither position-aware light hook is overridden by the block class. */
    public static boolean isCacheable(Block block) {
        return ELIGIBILITY.computeIfAbsent(block.getClass(), StateFlagCache::computeEligibility);
    }

    private static boolean computeEligibility(Class<?> blockClass) {
        return declaresBase(Block.class, blockClass, "getLightOpacity",
                IBlockState.class, IBlockAccess.class, BlockPos.class)
                && declaresBase(Block.class, blockClass, "getLightValue",
                IBlockState.class, IBlockAccess.class, BlockPos.class);
    }

    /**
     * True when the named method, as resolved on {@code type}, is still the
     * implementation declared by {@code base} (i.e. not overridden).
     */
    static boolean declaresBase(Class<?> base, Class<?> type, String name, Class<?>... params) {
        try {
            Method method = type.getMethod(name, params);
            return method.getDeclaringClass() == base;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    /** Test hook: drops all cached values and eligibility verdicts. */
    static void clearForTests() {
        cache = new int[4096];
        ELIGIBILITY.clear();
    }
}
