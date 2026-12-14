package dev.superchunk.lithium.common.block;

import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;

import java.util.List;

/**
 * Direct per-state cache slots mixed into {@code BlockStateContainer.StateImplementation}
 * so hot Lithium caches (pathing, collision shapes, light opacity/emission) avoid
 * {@code Block.getStateId(IBlockState)} ({@code HashBiMap.seekByValue}) lookups.
 */
public interface BlockStateFastCache {

    int superchunk$getPathNodeType();

    void superchunk$setPathNodeType(int packed);

    /**
     * @return {@code 1} if collision was served (hit, including empty box),
     *         {@code -1} if ineligible (miss, do not store),
     *         {@code 0} if unknown (miss, store on return).
     */
    int superchunk$serveCollision(BlockPos pos, AxisAlignedBB entityBox, List<AxisAlignedBB> collidingBoxes);

    byte superchunk$getCollisionKind();

    void superchunk$setCollisionNone();

    void superchunk$setCollisionIneligible();

    void superchunk$setCollisionBox(double minX, double minY, double minZ, double maxX, double maxY, double maxZ);

    int superchunk$getLightFlags();

    void superchunk$setLightFlags(int packed);
}
