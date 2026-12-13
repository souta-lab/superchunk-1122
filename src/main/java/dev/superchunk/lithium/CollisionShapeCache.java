package dev.superchunk.lithium;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Lithium {@code shapes} family, re-implemented for 1.12.2
 * (q-superchunk-port-0241). 1.12.2 has no VoxelShape; the equivalent hot
 * surface is {@code Block#addCollisionBoxToList}, which entity movement
 * calls for every block in the swept volume, and whose vanilla body is:
 * take {@code getCollisionBoundingBox(state, world, pos)} (by default the
 * state's bounding box offset by {@code pos}) and add it when it
 * intersects the query box.
 *
 * <p>For blocks that do not override either position-aware entry point
 * ({@code addCollisionBoxToList} or {@code getCollisionBoundingBox} —
 * checked reflectively, the same eligibility discipline as
 * {@link StateFlagCache}), the collision box is a pure function of the
 * block state plus {@code pos}, so the un-offset ("local") box is cached
 * per state id and the per-call work becomes one array read, one offset
 * and one intersection test. Blocks that override either entry point are
 * never cached and always take the vanilla path, so position- or
 * world-dependent collision semantics are never frozen — the
 * feature-level stand-down: whoever owns the semantics keeps them.
 *
 * <p>Original implementation written for this port.
 */
public final class CollisionShapeCache {

    private CollisionShapeCache() {
    }

    // Per state id: 0 = unknown, 1 = no collision box (NULL_AABB),
    // 2 = box stored in BOXES[id * 6 .. id * 6 + 5].
    private static volatile byte[] KIND = new byte[4096];
    private static volatile double[] BOXES = new double[4096 * 6];
    private static final ConcurrentHashMap<Class<?>, Boolean> ELIGIBILITY = new ConcurrentHashMap<>();

    /**
     * Serves the collision-box addition from the cache.
     *
     * @return true when the call was fully served (hit, including the
     * no-box case) and vanilla must not run; false on a miss, in which
     * case the caller lets vanilla run — the mixin stores the result
     * afterwards via {@link #store}.
     */
    public static boolean serve(IBlockState state, BlockPos pos, AxisAlignedBB entityBox,
                                java.util.List<AxisAlignedBB> collidingBoxes) {
        int id = Block.getStateId(state);
        byte[] kind = KIND;
        if (id >= kind.length) {
            return false;
        }
        byte k = kind[id];
        if (k == 0) {
            return false;
        }
        if (k == 1) {
            return true;
        }
        double[] boxes = BOXES;
        int o = id * 6;
        AxisAlignedBB box = new AxisAlignedBB(
                boxes[o] + pos.getX(), boxes[o + 1] + pos.getY(), boxes[o + 2] + pos.getZ(),
                boxes[o + 3] + pos.getX(), boxes[o + 4] + pos.getY(), boxes[o + 5] + pos.getZ());
        if (entityBox.intersects(box)) {
            collidingBoxes.add(box);
        }
        return true;
    }

    /**
     * Records the collision box vanilla produced for this state, as the
     * local (un-offset) box. No-op for ineligible blocks.
     */
    public static void store(IBlockState state, World world, BlockPos pos) {
        if (!isCacheable(state.getBlock())) {
            return;
        }
        AxisAlignedBB box = state.getCollisionBoundingBox(world, pos);
        int id = Block.getStateId(state);
        ensureCapacity(id);
        if (box == Block.NULL_AABB || box == null) {
            KIND[id] = 1;
            return;
        }
        double[] boxes = BOXES;
        int o = id * 6;
        boxes[o] = box.minX - pos.getX();
        boxes[o + 1] = box.minY - pos.getY();
        boxes[o + 2] = box.minZ - pos.getZ();
        boxes[o + 3] = box.maxX - pos.getX();
        boxes[o + 4] = box.maxY - pos.getY();
        boxes[o + 5] = box.maxZ - pos.getZ();
        KIND[id] = 2;
    }

    private static synchronized void ensureCapacity(int id) {
        if (id < KIND.length) {
            return;
        }
        int length = KIND.length;
        while (id >= length) {
            length *= 2;
        }
        byte[] biggerKind = new byte[length];
        System.arraycopy(KIND, 0, biggerKind, 0, KIND.length);
        KIND = biggerKind;
        double[] biggerBoxes = new double[length * 6];
        System.arraycopy(BOXES, 0, biggerBoxes, 0, BOXES.length);
        BOXES = biggerBoxes;
    }

    /** True when neither collision entry point is overridden by the block class. */
    public static boolean isCacheable(Block block) {
        return ELIGIBILITY.computeIfAbsent(block.getClass(), CollisionShapeCache::computeEligibility);
    }

    private static boolean computeEligibility(Class<?> blockClass) {
        return StateFlagCache.declaresBase(Block.class, blockClass, "addCollisionBoxToList",
                IBlockState.class, World.class, BlockPos.class, AxisAlignedBB.class,
                java.util.List.class, net.minecraft.entity.Entity.class, boolean.class)
                && StateFlagCache.declaresBase(Block.class, blockClass, "getCollisionBoundingBox",
                IBlockState.class, net.minecraft.world.IBlockAccess.class, BlockPos.class);
    }

    /** Test hook: drops all cached values and eligibility verdicts. */
    static void clearForTests() {
        KIND = new byte[4096];
        BOXES = new double[4096 * 6];
        ELIGIBILITY.clear();
    }
}
