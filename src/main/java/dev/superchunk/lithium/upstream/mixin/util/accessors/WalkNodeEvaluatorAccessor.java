package dev.superchunk.lithium.upstream.mixin.util.accessors;

import net.minecraft.pathfinding.PathNodeType;
import net.minecraft.pathfinding.WalkNodeProcessor;
import net.minecraft.world.IBlockAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * SuperChunk: {@code WalkNodeProcessor.getPathNodeTypeRaw} is protected in 1.12.2.
 * Lithium widened it with an access transformer upstream; here it is reached through an invoker.
 * Note: the 1.21 original exposed a static {@code getPathTypeFromState(BlockGetter, BlockPos)};
 * 1.12.2 has no such static helper, so the raw per-coordinate method is exposed instead.
 */
@Mixin(WalkNodeProcessor.class)
public interface WalkNodeEvaluatorAccessor {
    @Invoker("getPathNodeTypeRaw")
    PathNodeType lithium$getPathNodeTypeRaw(IBlockAccess blockAccess, int x, int y, int z);
}
