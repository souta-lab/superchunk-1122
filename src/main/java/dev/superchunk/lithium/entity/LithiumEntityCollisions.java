package dev.superchunk.lithium.entity;

import com.google.common.collect.AbstractIterator;
import dev.superchunk.lithium.entity.movement.ChunkAwareBlockCollisionSweeper;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.border.WorldBorder;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Transcription of upstream LithiumEntityCollisions (MC 1.21) for 1.12.2.
 *
 * Readings: Level -> World (there is no EntityGetter/CollisionGetter
 * interface in 1.12.2, both collapse to World), VoxelShape -> AxisAlignedBB
 * (Shapes.create(box) is the box itself, BooleanOp.AND join-emptiness is
 * AxisAlignedBB#intersects, shape.move is AxisAlignedBB#offset),
 * WorldHelper's entity-cache queries -> World#getEntitiesWithinAABBExcludingEntity
 * / World#getEntitiesInAABBexcluding (1.12.2 routes through
 * Chunk#getEntitiesWithinAABBForEntity over Chunk#entityLists), and Pos
 * (section-Y bookkeeping) -> the fixed 1.12.2 build height: sections are
 * y>>4 in [0,15], block Y in [0,255].
 */
public class LithiumEntityCollisions {
    public static final double EPSILON = 1.0E-7D;

    // 1.12.2 Pos equivalents (upstream Pos.BlockCoord / SectionYIndex read
    // the LevelHeightAccessor; 1.12.2 height is fixed at 256).
    static final int MIN_Y = 0;
    static final int MAX_Y_INCLUSIVE = 255;
    static int sectionYIndex(int blockY) { return MathHelper.clamp(blockY >> 4, 0, 15); }

    /**
     * [VanillaCopy] CollisionView#getBlockCollisions(Entity, Box) -> 1.12.2
     * World#getCollisionBoxes block portion, via the chunk-aware sweeper.
     */
    public static List<AxisAlignedBB> getBlockCollisions(World world, Entity entity, AxisAlignedBB box) {
        return new ChunkAwareBlockCollisionSweeper(world, entity, box).collectAll();
    }

    public static boolean doesBoxCollideWithBlocks(World world, @Nullable Entity entity, AxisAlignedBB box) {
        final ChunkAwareBlockCollisionSweeper sweeper = new ChunkAwareBlockCollisionSweeper(world, entity, box);
        final AxisAlignedBB shape = sweeper.computeNext();
        return shape != null;
    }

    public static boolean doesBoxCollideWithHardEntities(World view, @Nullable Entity entity, AxisAlignedBB box) {
        if (isBoxEmpty(box)) {
            return false;
        }
        return getEntityWorldBorderCollisionIterable(view, entity, box.grow(EPSILON), false).iterator().hasNext();
    }

    public static void appendEntityCollisions(List<AxisAlignedBB> entityCollisions, World world, Entity entity, AxisAlignedBB box) {
        if (isBoxEmpty(box)) {
            return;
        }
        AxisAlignedBB expandedBox = box.grow(EPSILON);

        // upstream: WorldHelper.getEntitiesForCollision(world, expandedBox, entity)
        List<Entity> others = world.getEntitiesWithinAABBExcludingEntity(entity, expandedBox);
        for (Entity otherEntity : others) {
            // upstream gates: entity == null ? other.canBeCollidedWith()
            //                  : entity.canCollideWith(other)
            // 1.12.2 has no canCollideWith; World#getCollisionBoxes uses
            // !entityIn.isRidingSameEntity(entity) plus a non-null
            // Entity#getCollisionBoundingBox. Note (1.12.2): keep both gates.
            if (entity == null) {
                if (!otherEntity.canBeCollidedWith()) {
                    continue;
                }
            } else if (entity.isRidingSameEntity(otherEntity) || !otherEntity.canBeCollidedWith()
                    || otherEntity.getCollisionBoundingBox() == null) {
                continue;
            }

            entityCollisions.add(otherEntity.getEntityBoundingBox());
        }
    }

    public static void appendWorldBorderCollision(ArrayList<AxisAlignedBB> worldBorderCollisions, Entity entity, AxisAlignedBB box) {
        WorldBorder worldBorder = entity.world.getWorldBorder();
        //TODO this might be different regarding 1e-7 margins
        // 1.12.2 WorldBorder has no getCollisionShape: vanilla World#getCollisionBoxes
        // substitutes stone blocks outside the border. The single complement box
        // below is the closest AxisAlignedBB-list reading. Note (1.12.2).
        if (!isWithinWorldBorder(worldBorder, box) && isWithinWorldBorder(worldBorder, entity.getEntityBoundingBox())) {
            worldBorderCollisions.add(getWorldBorderCollisionBox(worldBorder, box));
        }
    }

    private static AxisAlignedBB getWorldBorderCollisionBox(WorldBorder border, AxisAlignedBB box) {
        return new AxisAlignedBB(
                Math.floor(border.minX()), box.minY, Math.floor(border.minZ()),
                Math.ceil(border.maxX()), box.maxY, Math.ceil(border.maxZ()));
    }

    public static Iterable<AxisAlignedBB> getEntityWorldBorderCollisionIterable(final World view, @Nullable final Entity entity, final AxisAlignedBB box, final boolean includeWorldBorder) {
        return new Iterable<AxisAlignedBB>() {
            private List<Entity> entityList;
            private int nextFilterIndex;

            @Override
            public Iterator<AxisAlignedBB> iterator() {
                return new AbstractIterator<AxisAlignedBB>() {
                    int index = 0;
                    boolean consumedWorldBorder = false;

                    @Override
                    protected AxisAlignedBB computeNext() {
                        if (entityList == null) {
                            entityList = view.getEntitiesWithinAABBExcludingEntity(entity, box);
                            nextFilterIndex = 0;
                        }
                        List<Entity> list = entityList;
                        Entity otherEntity;
                        do {
                            if (this.index >= list.size()) {
                                if (includeWorldBorder && !this.consumedWorldBorder) {
                                    this.consumedWorldBorder = true;
                                    WorldBorder worldBorder = entity.world.getWorldBorder();
                                    // Same world-border complement-box substitution as appendWorldBorderCollision; see the Note there. Note (1.12.2).
                                    if (!isWithinWorldBorder(worldBorder, box) && isWithinWorldBorder(worldBorder, entity.getEntityBoundingBox())) {
                                        return getWorldBorderCollisionBox(worldBorder, box);
                                    }
                                }
                                return this.endOfData();
                            }

                            otherEntity = list.get(this.index);
                            if (this.index >= nextFilterIndex) {
                                if (entity == null) {
                                    if (!otherEntity.canBeCollidedWith()) {
                                        otherEntity = null;
                                    }
                                } else if (entity.isRidingSameEntity(otherEntity) || !otherEntity.canBeCollidedWith()
                                        || otherEntity.getCollisionBoundingBox() == null) {
                                    otherEntity = null;
                                }
                                nextFilterIndex++;
                            }
                            this.index++;
                        } while (otherEntity == null);

                        return otherEntity.getEntityBoundingBox();
                    }
                };
            }
        };
    }

    public static boolean isWithinWorldBorder(WorldBorder border, AxisAlignedBB box) {
        // 1.12.2 names: getMinX()->minX() etc.
        double wboxMinX = Math.floor(border.minX());
        double wboxMinZ = Math.floor(border.minZ());

        double wboxMaxX = Math.ceil(border.maxX());
        double wboxMaxZ = Math.ceil(border.maxZ());

        return box.minX >= wboxMinX && box.minX <= wboxMaxX && box.minZ >= wboxMinZ && box.minZ <= wboxMaxZ &&
                box.maxX >= wboxMinX && box.maxX <= wboxMaxX && box.maxZ >= wboxMinZ && box.maxZ <= wboxMaxZ;
    }

    private static boolean isBoxEmpty(AxisAlignedBB box) {
        // upstream: box.getSize() <= EPSILON; 1.12.2 equivalent measure
        return box.getAverageEdgeLength() <= EPSILON;
    }

    public static boolean doesBoxCollideWithWorldBorder(World collisionView, Entity entity, AxisAlignedBB box) {
        if (isWithinWorldBorder(collisionView.getWorldBorder(), box)) {
            return false;
        } else {
            AxisAlignedBB worldBorderShape = getWorldBorderCollision(collisionView, entity, box);
            return worldBorderShape != null && worldBorderShape.intersects(box);
        }
    }

    @Nullable
    public static AxisAlignedBB getWorldBorderCollision(World collisionView, @Nullable Entity entity, AxisAlignedBB box) {
        WorldBorder worldBorder = collisionView.getWorldBorder();
        // upstream: worldBorder.isInsideCloseToBorder(entity, box) ? getCollisionShape() : null
        // 1.12.2 WorldBorder has neither; contains(AABB) is the surviving predicate.
        return !worldBorder.contains(box) && entity != null && worldBorder.contains(entity.getEntityBoundingBox())
                ? getWorldBorderCollisionBox(worldBorder, box) : null;
    }

    public static @Nullable AxisAlignedBB getSupportingCollisionForEntity(World world, @Nullable Entity entity, AxisAlignedBB entityBoundingBox) {
        if (entity instanceof SupportingBlockCollisionShapeProvider) {
            SupportingBlockCollisionShapeProvider supportingBlockCollisionShapeProvider = (SupportingBlockCollisionShapeProvider) entity;
            AxisAlignedBB voxelShape = supportingBlockCollisionShapeProvider.lithium$getCollisionShapeBelow();
            if (voxelShape != null) {
                return voxelShape;
            }
        }
        return getCollisionShapeBelowEntityFallback(world, entity, entityBoundingBox);
    }

    @Nullable
    private static AxisAlignedBB getCollisionShapeBelowEntityFallback(World world, Entity entity, AxisAlignedBB entityBoundingBox) {
        int x = MathHelper.floor(entityBoundingBox.minX + (entityBoundingBox.maxX - entityBoundingBox.minX) / 2);
        int y = MathHelper.floor(entityBoundingBox.minY);
        int z = MathHelper.floor(entityBoundingBox.minZ + (entityBoundingBox.maxZ - entityBoundingBox.minZ) / 2);
        if (world.isOutsideBuildHeight(new BlockPos(x, y, z))) {
            return null;
        }
        // upstream: ChunkStatus.FULL, create=false lookup; 1.12.2 World#isChunkLoaded(x,z,false)
        // is the non-creating loaded-chunk test, then World#getChunk(int,int).
        if (world.getChunkProvider().getLoadedChunk(x >> 4, z >> 4) == null) {
            return null;
        }
        Chunk chunk = world.getChunk(x >> 4, z >> 4);
        if (chunk != null) {
            ExtendedBlockStorage[] sections = chunk.getBlockStorageArray();
            int sectionIndex = sectionYIndex(y);
            ExtendedBlockStorage cachedChunkSection = sections == null ? null : sections[sectionIndex];
            if (cachedChunkSection == null) {
                return null;
            }
            AxisAlignedBB local = cachedChunkSection.get(x & 15, y & 15, z & 15)
                    .getCollisionBoundingBox(world, new BlockPos(x, y, z));
            return local == null ? null : local.offset(x, y, z);
        }
        return null;
    }

    public static boolean addLastBlockCollisionIfRequired(boolean addLastBlockCollision, ChunkAwareBlockCollisionSweeper blockCollisionSweeper, List<AxisAlignedBB> list) {
        if (addLastBlockCollision) {
            AxisAlignedBB lastCollision = blockCollisionSweeper.getLastCollision();
            if (lastCollision != null) {
                list.add(lastCollision);
            }
        }
        return false;
    }

    public static AxisAlignedBB getSmallerBoxForSingleAxisMovement(net.minecraft.util.math.Vec3d movement, AxisAlignedBB entityBoundingBox, double velY, double velX, double velZ) {
        double minX = entityBoundingBox.minX;
        double minY = entityBoundingBox.minY;
        double minZ = entityBoundingBox.minZ;
        double maxX = entityBoundingBox.maxX;
        double maxY = entityBoundingBox.maxY;
        double maxZ = entityBoundingBox.maxZ;

        if (velY > 0) {
            minY = maxY;
            maxY += velY;
        } else if (velY < 0) {
            maxY = minY;
            minY += velY;
        } else if (velX > 0) {
            minX = maxX;
            maxX += velX;
        } else if (velX < 0) {
            maxX = minX;
            minX += velX;
        } else if (velZ > 0) {
            minZ = maxZ;
            maxZ += velZ;
        } else if (velZ < 0) {
            maxZ = minZ;
            minZ += velZ;
        } else {
            // upstream: entityBoundingBox.expandTowards(movement); 1.12.2: expand(x,y,z)
            return entityBoundingBox.expand(movement.x, movement.y, movement.z);
        }

        return new AxisAlignedBB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    public static boolean addEntityCollisionsIfRequired(boolean getEntityCollisions, @Nullable Entity entity, World world, List<AxisAlignedBB> entityCollisions, AxisAlignedBB movementSpace) {
        if (getEntityCollisions) {
            appendEntityCollisions(entityCollisions, world, entity, movementSpace);
        }
        return false;
    }
    public static boolean addWorldBorderCollisionIfRequired(boolean getWorldBorderCollision, @Nullable Entity entity, ArrayList<AxisAlignedBB> worldBorderCollisions, AxisAlignedBB movementSpace) {
        if (getWorldBorderCollision && entity != null) {
            appendWorldBorderCollision(worldBorderCollisions, entity, movementSpace);
        }
        return false;
    }

    public interface SupportingBlockCollisionShapeProvider {

        @Nullable AxisAlignedBB lithium$getCollisionShapeBelow();
    }
}
