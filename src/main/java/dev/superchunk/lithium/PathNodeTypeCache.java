package dev.superchunk.lithium;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityLiving;
import net.minecraft.pathfinding.PathNodeType;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-state cache of {@code WalkNodeProcessor.getPathNodeTypeRaw} results —
 * the 1.12.2 original corresponding to Lithium's {@code ai.pathing}
 * (BlockStatePathingCache) family (q-superchunk-port-0218).
 *
 * <p>The vanilla raw evaluation consults, in order: the Forge hook
 * {@code Block#getAiPathNodeType(state, world, pos, entity)}, the state
 * material, block identity, and state properties (door/trapdoor/gate open
 * flags, rail shape). With the vanilla-default hook chain every one of
 * those inputs is a function of the block state alone, so the result can
 * be cached by state id.
 *
 * <p>The hook chain is <em>not</em> state-local in general: the 4-arg hook
 * delegates to the deprecated 3-arg hook, whose vanilla body consults
 * {@code Block#isBurning(world, pos)}. A block is therefore cacheable only
 * while all three methods — both {@code getAiPathNodeType} overloads and
 * {@code isBurning} — are still the implementations declared by
 * {@link Block} itself, verified reflectively once per block class. Any
 * override opts the block out permanently (for that class) and it is
 * always evaluated by the vanilla code path. As with
 * {@link StateFlagCache}, whoever owns custom semantics keeps them; the
 * cache never freezes a position- or entity-dependent answer.
 *
 * <p>{@code Block#isPassable} is deliberately <em>not</em> part of the
 * condition: {@code getPathNodeTypeRaw} never consults it (verified
 * against the 1.12.2 source), and requiring it would wrongly exclude
 * fences and doors — whose raw results (FENCE / DOOR_*) come from the
 * state-keyed identity/property branches — for a hook the cached function
 * does not call.
 */
public final class PathNodeTypeCache {

    private PathNodeTypeCache() {
    }

    // Per state id: 0 = unknown (or not cacheable — those are never stored),
    // otherwise PathNodeType ordinal + 1.
    private static volatile int[] cache = new int[4096];
    private static final ConcurrentHashMap<Class<?>, Boolean> ELIGIBILITY = new ConcurrentHashMap<>();

    /** Cached raw path node type for the state, or null on a miss / ineligible block. */
    public static PathNodeType lookup(IBlockState state) {
        // Eligibility first: Block.getStateId is only meaningful for
        // registered blocks, and ineligible blocks must never be served
        // from (or aliased into) the cache.
        if (!isCacheable(state.getBlock())) {
            return null;
        }
        int id = Block.getStateId(state);
        int[] snapshot = cache;
        if (id < 0 || id >= snapshot.length) {
            return null;
        }
        int packed = snapshot[id];
        if (packed > 0) {
            return PathNodeType.values()[packed - 1];
        }
        return null;
    }

    /** Records a vanilla-computed result for the state, if the block is cacheable. */
    public static void store(IBlockState state, PathNodeType type) {
        if (type == null || !isCacheable(state.getBlock())) {
            return;
        }
        int id = Block.getStateId(state);
        if (id < 0) {
            return;
        }
        int[] snapshot = cache;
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
