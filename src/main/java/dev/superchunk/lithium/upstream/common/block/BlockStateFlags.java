package dev.superchunk.lithium.upstream.common.block;

import it.unimi.dsi.fastutil.objects.Reference2BooleanArrayMap;
import dev.superchunk.lithium.upstream.common.entity.FluidCachingEntity;
import dev.superchunk.lithium.upstream.common.reflection.ReflectionUtil;
import net.minecraft.entity.Entity;
import net.minecraft.init.Blocks;
import net.minecraft.block.state.IBlockState;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import java.util.ArrayList;

public class BlockStateFlags {
    public static final boolean ENABLED = BlockCountingSection.class.isAssignableFrom(ExtendedBlockStorage.class);

    public static final int NUM_LISTENING_FLAGS;
    public static final ListeningBlockStatePredicate[] LISTENING_FLAGS;
    public static final int LISTENING_MASK_OR;

    //Listening Flag
    public static final ListeningBlockStatePredicate ANY;

    public static final int NUM_TRACKED_FLAGS;
    public static final TrackedBlockStatePredicate[] TRACKED_FLAGS;

    //Counting flags
    public static final TrackedBlockStatePredicate OVERSIZED_SHAPE;
    public static final TrackedBlockStatePredicate PATH_NOT_OPEN;
    public static final TrackedBlockStatePredicate WATER;
    public static final TrackedBlockStatePredicate LAVA;

    public static final TrackedBlockStatePredicate[] FLAGS;

    //Non counting flags
    public static final TrackedBlockStatePredicate ENTITY_TOUCHABLE;

    static {
        Reference2BooleanArrayMap<ListeningBlockStatePredicate> listeningFlags = new Reference2BooleanArrayMap<>();

        ANY = new ListeningBlockStatePredicate(listeningFlags.size()) {
            @Override
            public boolean test(IBlockState operand) {
                return true;
            }
        };
        //false -> we listen to changes of all blocks that pass the predicate test.
        //true -> we only listen to changes of the predicate test result
        listeningFlags.put(ANY, false);

        NUM_LISTENING_FLAGS = listeningFlags.size();
        int listenMaskOR = 0;
        int iteration = 0;
        for (var entry : listeningFlags.reference2BooleanEntrySet()) {
            boolean listenOnlyXOR = entry.getBooleanValue();
            listenMaskOR |= listenOnlyXOR ? 0 : 1 << iteration;
        }
        LISTENING_MASK_OR = listenMaskOR;
        LISTENING_FLAGS = listeningFlags.keySet().toArray(new ListeningBlockStatePredicate[NUM_LISTENING_FLAGS]);


        ArrayList<TrackedBlockStatePredicate> countingFlags = new ArrayList<>(listeningFlags.keySet());

        OVERSIZED_SHAPE = new TrackedBlockStatePredicate(countingFlags.size()) {
            @Override
            public boolean test(IBlockState operand) {
                // 1.12.2 adaptation (q-0263): no hasLargeCollisionShape; use the collision
                // box and treat anything exceeding the unit cube as oversized. A null-access
                // failure is treated as oversized (conservative: keeps the slow path).
                try {
                    net.minecraft.util.math.AxisAlignedBB box = operand.getCollisionBoundingBox(null, net.minecraft.util.math.BlockPos.ORIGIN);
                    return box != null && (box.minX < 0.0 || box.minY < 0.0 || box.minZ < 0.0 || box.maxX > 1.0 || box.maxY > 1.0 || box.maxZ > 1.0);
                } catch (Throwable t) {
                    return true;
                }
            }
        };
        countingFlags.add(OVERSIZED_SHAPE);

        if (FluidCachingEntity.class.isAssignableFrom(Entity.class)) {
            WATER = new TrackedBlockStatePredicate(countingFlags.size()) {
                @Override
                public boolean test(IBlockState operand) {
                    return operand.getMaterial() == net.minecraft.block.material.Material.WATER;
                }
            };
            countingFlags.add(WATER);

            LAVA = new TrackedBlockStatePredicate(countingFlags.size()) {
                @Override
                public boolean test(IBlockState operand) {
                    return operand.getMaterial() == net.minecraft.block.material.Material.LAVA;
                }
            };
            countingFlags.add(LAVA);
        } else {
            WATER = null;
            LAVA = null;
        }

        // 1.12.2 adaptation (q-0263): the ai/pathing category (BlockStatePathingCache /
        // PathNodeCache) was never ported to this branch, so the path flag stays disabled,
        // exactly like the upstream else-branch when the cache mixin is absent.
        PATH_NOT_OPEN = null;

        NUM_TRACKED_FLAGS = countingFlags.size();
        TRACKED_FLAGS = countingFlags.toArray(new TrackedBlockStatePredicate[NUM_TRACKED_FLAGS]);

        ArrayList<TrackedBlockStatePredicate> flags = new ArrayList<>(countingFlags);

        ENTITY_TOUCHABLE = new TrackedBlockStatePredicate(countingFlags.size()) {
            @Override
            public boolean test(IBlockState operand) {
                return ReflectionUtil.isBlockStateEntityTouchable(operand) || operand.getBlock() == Blocks.LAVA || operand.getBlock() == Blocks.FIRE; //Fire and Lava explicit as they need to be added to the set of touched blocks too
            }
        };
        flags.add(ENTITY_TOUCHABLE);

        FLAGS = flags.toArray(new TrackedBlockStatePredicate[0]);
    }
}
