// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.collisions.movement;

import dev.superchunk.lithium.entity.LithiumEntityCollisions;
import dev.superchunk.lithium.entity.movement.ChunkAwareBlockCollisionSweeper;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Transcription of upstream movement/EntityMixin (MC 1.21).
 *
 * 1.12.2 reading: Entity#collide(Vec3) and the static
 * Entity#collideBoundingBox/collectColliders helpers do not exist; the
 * whole axis-clamp loop lives inline in Entity#move(MoverType, double,
 * double, double), which first materialises
 * World#getCollisionBoxes(this, bbox.expand(x,y,z)) and then applies
 * AxisAlignedBB#calculateX/Y/ZOffset per axis (Y, then X, then Z — note
 * 1.12.2's fixed order differs from upstream's bigger-of-X/Z-first order).
 * Shapes.collide(axis, box, shapes, movement) therefore becomes a plain
 * loop of calculate*Offset calls, and the postponed-entity-collision
 * optimisation (redirect getEntityCollisions -> empty list, add entities
 * only if an axis still has movement left) cannot be expressed without
 * redirecting inside Entity#move. That wiring is kept below as
 * TODO(verify) with the upstream injections preserved in comments; the
 * axis-clamp core (lithium$collideMovement) is transcribed faithfully.
 *
 * Upstream LazyList (lazy sweeper-backed list) is collapsed: the sweeper
 * is consumed through its Iterator directly per axis, which drains it on
 * first use — same clamped result as vanilla's loop over the full list,
 * but the last-collision-1e-7 deferral then relies solely on
 * ChunkAwareBlockCollisionSweeper#getLastCollisionIterator. TODO(verify)
 */
@Mixin(Entity.class)
public abstract class EntityMixin {
    @Shadow
    public World world;

    @Shadow
    public abstract AxisAlignedBB getEntityBoundingBox();

    // TODO(verify): injection point. Upstream originals:
    //   @Redirect(method="collide(Vec3)", at=@At(INVOKE Level#getEntityCollisions))
    //     postponeGetEntities(...) sets @Share("requireAddEntities") and returns empty list.
    //   @Redirect(method="collide(Vec3)", at=@At(INVOKE Entity#collideBoundingBox(...)))
    //     collideMovementWithPostponedGetEntities(...) -> lithium$CollideMovement(...)
    //   @ModifyVariable(method="collide(Vec3)", at=@At(INVOKE collectColliders, BEFORE))
    //     collectEntities(...) appends entity collisions when requireAddEntities is set.
    //   @Overwrite public static Vec3 collideBoundingBox(...) -> lithium$CollideMovement(...)

    @Unique
    private static double lithium$collideAxis(EnumFacingAxis axis, AxisAlignedBB entityBoundingBox,
                                              Iterator<AxisAlignedBB> blockCollisions, double movement) {
        // upstream: Shapes.collide(Direction.Axis.Y/X/Z, box, shapes, movement)
        while (blockCollisions.hasNext()) {
            AxisAlignedBB shape = blockCollisions.next();
            if (axis == EnumFacingAxis.Y) {
                movement = shape.calculateYOffset(entityBoundingBox, movement);
            } else if (axis == EnumFacingAxis.X) {
                movement = shape.calculateXOffset(entityBoundingBox, movement);
            } else {
                movement = shape.calculateZOffset(entityBoundingBox, movement);
            }
        }
        return movement;
    }

    private enum EnumFacingAxis { X, Y, Z }

    /**
     * @reason Replace with optimized implementation (upstream @Overwrite of
     * Entity#collideBoundingBox; no such method in 1.12.2 — see class comment)
     */
    @Unique
    private static Vec3d lithium$CollideMovement(@Nullable Entity entity, Vec3d movement, AxisAlignedBB entityBoundingBox, World world, List<AxisAlignedBB> entityCollisions) {
        //vanilla order: entities, world border, blocks.
        // The most important ordering constraint is that the last collision is last, since the result is not clipped to 0 when it is <1e-7.
        // Other reordering of collisions does not seem to matter.
        double movementX = movement.x;
        double movementY = movement.y;
        double movementZ = movement.z;
        boolean isSingleAxisMovement = (movementX == 0D ? 0 : 1) + (movementY == 0D ? 0 : 1) + (movementZ == 0D ? 0 : 1) == 1;

        if (movementY < 0D) {
            AxisAlignedBB voxelShape = LithiumEntityCollisions.getSupportingCollisionForEntity(world, entity, entityBoundingBox);
            if (voxelShape != null) {
                double v = voxelShape.calculateYOffset(entityBoundingBox, movementY);
                if (v == 0) {
                    if (isSingleAxisMovement) {
                        return Vec3d.ZERO;
                    }
                    movementY = 0D;
                    isSingleAxisMovement = (movementX == 0D ? 0 : 1) + (movementZ == 0D ? 0 : 1) == 1;
                }
            }
        }

        AxisAlignedBB movementSpace;
        if (isSingleAxisMovement) {
            movementSpace = LithiumEntityCollisions.getSmallerBoxForSingleAxisMovement(movement, entityBoundingBox, movementY, movementX, movementZ);
        } else {
            movementSpace = entityBoundingBox.expand(movement.x, movement.y, movement.z);
        }

        boolean shouldAddEntities = true;
        boolean shouldAddWorldBorder = true;
        boolean shouldAddLastBlock = true;
        ChunkAwareBlockCollisionSweeper blockCollisionSweeper = new ChunkAwareBlockCollisionSweeper(world, entity, movementSpace, true);

        // upstream: LazyList<AxisAlignedBB> blockCollisions = new LazyList<>(new ArrayList<>(), blockCollisionSweeper);
        Iterator<AxisAlignedBB> blockCollisions = blockCollisionSweeper;
        ArrayList<AxisAlignedBB> worldBorderAndLastBlockCollision = new ArrayList<AxisAlignedBB>(2);

        if (movementY != 0.0) {
            movementY = lithium$collideAxis(EnumFacingAxis.Y, entityBoundingBox, blockCollisions, movementY);
            if (movementY != 0.0) {
                shouldAddEntities = LithiumEntityCollisions.addEntityCollisionsIfRequired(shouldAddEntities, entity, world, entityCollisions, movementSpace);
                shouldAddWorldBorder = LithiumEntityCollisions.addWorldBorderCollisionIfRequired(shouldAddWorldBorder, entity, worldBorderAndLastBlockCollision, movementSpace);
                shouldAddLastBlock = LithiumEntityCollisions.addLastBlockCollisionIfRequired(shouldAddLastBlock, blockCollisionSweeper, worldBorderAndLastBlockCollision);
                if (!entityCollisions.isEmpty()) {
                    movementY = lithium$collideAxis(EnumFacingAxis.Y, entityBoundingBox, entityCollisions.iterator(), movementY);
                }
                if (!worldBorderAndLastBlockCollision.isEmpty()) {
                    movementY = lithium$collideAxis(EnumFacingAxis.Y, entityBoundingBox, worldBorderAndLastBlockCollision.iterator(), movementY);
                }

                if (movementY != 0.0) {
                    entityBoundingBox = entityBoundingBox.offset(0.0, movementY, 0.0);
                }
            }
        }
        boolean zMovementBiggerThanXMovement = Math.abs(movementX) < Math.abs(movementZ);
        if (zMovementBiggerThanXMovement) {
            movementZ = lithium$collideAxis(EnumFacingAxis.Z, entityBoundingBox, blockCollisions, movementZ);
            if (movementZ != 0.0) {
                shouldAddEntities = LithiumEntityCollisions.addEntityCollisionsIfRequired(shouldAddEntities, entity, world, entityCollisions, movementSpace);
                shouldAddWorldBorder = LithiumEntityCollisions.addWorldBorderCollisionIfRequired(shouldAddWorldBorder, entity, worldBorderAndLastBlockCollision, movementSpace);
                shouldAddLastBlock = LithiumEntityCollisions.addLastBlockCollisionIfRequired(shouldAddLastBlock, blockCollisionSweeper, worldBorderAndLastBlockCollision);
                if (!entityCollisions.isEmpty()) {
                    movementZ = lithium$collideAxis(EnumFacingAxis.Z, entityBoundingBox, entityCollisions.iterator(), movementZ);
                }
                if (!worldBorderAndLastBlockCollision.isEmpty()) {
                    movementZ = lithium$collideAxis(EnumFacingAxis.Z, entityBoundingBox, worldBorderAndLastBlockCollision.iterator(), movementZ);
                }

                if (movementZ != 0.0) {
                    entityBoundingBox = entityBoundingBox.offset(0.0, 0.0, movementZ);
                }
            }
        }
        if (movementX != 0.0) {
            movementX = lithium$collideAxis(EnumFacingAxis.X, entityBoundingBox, blockCollisions, movementX);
            if (movementX != 0.0) {
                shouldAddEntities = LithiumEntityCollisions.addEntityCollisionsIfRequired(shouldAddEntities, entity, world, entityCollisions, movementSpace);
                shouldAddWorldBorder = LithiumEntityCollisions.addWorldBorderCollisionIfRequired(shouldAddWorldBorder, entity, worldBorderAndLastBlockCollision, movementSpace);
                shouldAddLastBlock = LithiumEntityCollisions.addLastBlockCollisionIfRequired(shouldAddLastBlock, blockCollisionSweeper, worldBorderAndLastBlockCollision);
                if (!entityCollisions.isEmpty()) {
                    movementX = lithium$collideAxis(EnumFacingAxis.X, entityBoundingBox, entityCollisions.iterator(), movementX);
                }
                if (!worldBorderAndLastBlockCollision.isEmpty()) {
                    movementX = lithium$collideAxis(EnumFacingAxis.X, entityBoundingBox, worldBorderAndLastBlockCollision.iterator(), movementX);
                }

                if (movementX != 0.0) {
                    entityBoundingBox = entityBoundingBox.offset(movementX, 0.0, 0.0);
                }
            }
        }
        if (!zMovementBiggerThanXMovement && movementZ != 0.0) {
            movementZ = lithium$collideAxis(EnumFacingAxis.Z, entityBoundingBox, blockCollisions, movementZ);
            if (movementZ != 0.0) {
                shouldAddEntities = LithiumEntityCollisions.addEntityCollisionsIfRequired(shouldAddEntities, entity, world, entityCollisions, movementSpace);
                shouldAddWorldBorder = LithiumEntityCollisions.addWorldBorderCollisionIfRequired(shouldAddWorldBorder, entity, worldBorderAndLastBlockCollision, movementSpace);
                shouldAddLastBlock = LithiumEntityCollisions.addLastBlockCollisionIfRequired(shouldAddLastBlock, blockCollisionSweeper, worldBorderAndLastBlockCollision);
                if (!entityCollisions.isEmpty()) {
                    movementZ = lithium$collideAxis(EnumFacingAxis.Z, entityBoundingBox, entityCollisions.iterator(), movementZ);
                }
                if (!worldBorderAndLastBlockCollision.isEmpty()) {
                    movementZ = lithium$collideAxis(EnumFacingAxis.Z, entityBoundingBox, worldBorderAndLastBlockCollision.iterator(), movementZ);
                }
            }
        }

        return new Vec3d(movementX, movementY, movementZ);
    }
}
