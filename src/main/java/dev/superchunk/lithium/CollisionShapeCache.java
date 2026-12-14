package dev.superchunk.lithium;

import dev.superchunk.lithium.common.block.BlockStateFastCache;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.concurrent.ConcurrentHashMap;

public final class CollisionShapeCache {

    private CollisionShapeCache() {
    }

    // Per state id: 0 = unknown, 1 = no collision box (NULL_AABB),
    // 2 = box stored in BOXES[id * 6 .. id * 6 + 5].
    private static volatile byte[] KIND = new byte[4096];
    private static volatile double[] BOXES = new double[4096 * 6];
    private static final ConcurrentHashMap<Class<?>, Boolean> ELIGIBILITY = new ConcurrentHashMap<>();

    public static boolean serve(IBlockState state, BlockPos pos, AxisAlignedBB entityBox,
                                java.util.List<AxisAlignedBB> collidingBoxes) {
        if (state instanceof BlockStateFastCache) {
            return ((BlockStateFastCache) state).superchunk$serveCollision(pos, entityBox, collidingBoxes) > 0;
        }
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
        int px = pos.getX();
        int py = pos.getY();
        int pz = pos.getZ();
        double minX = boxes[o] + px;
        double minY = boxes[o + 1] + py;
        double minZ = boxes[o + 2] + pz;
        double maxX = boxes[o + 3] + px;
        double maxY = boxes[o + 4] + py;
        double maxZ = boxes[o + 5] + pz;
        if (entityBox.intersects(minX, minY, minZ, maxX, maxY, maxZ)) {
            collidingBoxes.add(new AxisAlignedBB(minX, minY, minZ, maxX, maxY, maxZ));
        }
        return true;
    }

    public static void store(IBlockState state, World world, BlockPos pos) {
        if (state instanceof BlockStateFastCache) {
            BlockStateFastCache fast = (BlockStateFastCache) state;
            if (fast.superchunk$getCollisionKind() != 0) {
                return;
            }
            if (!isCacheable(state.getBlock())) {
                fast.superchunk$setCollisionIneligible();
                return;
            }
            AxisAlignedBB box = state.getCollisionBoundingBox(world, pos);
            if (box == Block.NULL_AABB || box == null) {
                fast.superchunk$setCollisionNone();
                return;
            }
            fast.superchunk$setCollisionBox(
                    box.minX - pos.getX(), box.minY - pos.getY(), box.minZ - pos.getZ(),
                    box.maxX - pos.getX(), box.maxY - pos.getY(), box.maxZ - pos.getZ());
            return;
        }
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

    static void clearForTests() {
        KIND = new byte[4096];
        BOXES = new double[4096 * 6];
        ELIGIBILITY.clear();
    }
}
