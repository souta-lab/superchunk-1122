// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.lithium.entity.movement;

import com.google.common.collect.AbstractIterator;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

import static dev.superchunk.lithium.entity.LithiumEntityCollisions.EPSILON;

/**
 * Transcription of upstream ChunkAwareBlockCollisionSweeper (MC 1.21) for 1.12.2.
 *
 * The chunk-section-at-a-time sweep (and its oversized-block edge extension
 * plus last-collision-1e-7 ordering) is preserved. 1.12.2 readings:
 * LevelChunkSection -> ExtendedBlockStorage (Chunk#getBlockStorageArray()[y>>4],
 * section "hasOnlyAir" -> storage == null || storage.isEmpty()),
 * BlockState#getCollisionShape(world,pos,context) -> per-state
 * IBlockState#addCollisionBoxToList(world,pos,box,out,entity,true), which is
 * what vanilla World#getCollisionBoxes itself calls; there is no
 * CollisionContext in 1.12.2 (the entity argument carries that role).
 * BlockCountingSection/BlockStateFlags (oversized-shape tracking) do not
 * exist in 1.12.2, so hasChunkSectionOversizedBlocks always answers true,
 * exactly like upstream when the section mixin is not loaded.
 */
public class ChunkAwareBlockCollisionSweeper extends AbstractIterator<AxisAlignedBB> {

    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

    private final AxisAlignedBB box;
    private final World world;
    private final @Nullable Entity entity;

    //limits of the area without extension for oversized blocks
    private final int minX, minY, minZ, maxX, maxY, maxZ;

    private int chunkX, chunkYIndex, chunkZ;
    private int cStartX, cStartZ;
    private int cEndX, cEndZ;
    private int cX, cY, cZ;

    private int maxHitX;
    private int maxHitY;
    private int maxHitZ;
    private AxisAlignedBB maxShape;
    private final boolean hideLastCollision;

    private int cTotalSize;
    private int cIterated;

    private boolean sectionOversizedBlocks;
    private Chunk cachedChunk;
    private ExtendedBlockStorage cachedChunkSection;

    public ChunkAwareBlockCollisionSweeper(World world, @Nullable Entity entity, AxisAlignedBB box) {
        this(world, entity, box, false);
    }
    public ChunkAwareBlockCollisionSweeper(World world, @Nullable Entity entity, AxisAlignedBB box, boolean hideLastCollision) {
        this.box = box;
        this.entity = entity;
        this.world = world;

        this.minX = MathHelper.floor(box.minX - EPSILON);
        this.maxX = MathHelper.floor(box.maxX + EPSILON);
        this.minY = MathHelper.clamp(MathHelper.floor(box.minY - EPSILON), 0, 255);
        this.maxY = MathHelper.clamp(MathHelper.floor(box.maxY + EPSILON), 0, 255);
        this.minZ = MathHelper.floor(box.minZ - EPSILON);
        this.maxZ = MathHelper.floor(box.maxZ + EPSILON);

        this.chunkX = expandMin(this.minX) >> 4;
        this.chunkZ = expandMin(this.minZ) >> 4;

        this.cIterated = 0;
        this.cTotalSize = 0;

        this.maxHitX = Integer.MIN_VALUE;
        this.maxHitY = Integer.MIN_VALUE;
        this.maxHitZ = Integer.MIN_VALUE;
        this.maxShape = null;
        this.hideLastCollision = hideLastCollision;

        this.chunkX--;
    }

    @Nullable
    public AxisAlignedBB getLastCollision() {
        return this.maxShape;
    }

    public Iterator<AxisAlignedBB> getLastCollisionIterator() {
        return new Iterator<AxisAlignedBB>() {
            @Override
            public boolean hasNext() {
                return hideLastCollision && maxShape != null;
            }

            @Override
            public AxisAlignedBB next() {
                if (this.hasNext()) {
                    AxisAlignedBB previousMaxShape = maxShape;
                    maxShape = null;
                    return previousMaxShape;
                }
                throw new NoSuchElementException();
            }
        };
    }

    private boolean nextSection() {
        do {
            do {
                if (
                        this.cachedChunk != null &&
                        this.chunkYIndex < 15 &&
                        this.chunkYIndex < sectionYIndex(expandMax(this.maxY))
                ) {
                    this.chunkYIndex++;
                    this.cachedChunkSection = getSection(this.cachedChunk, this.chunkYIndex);
                } else {
                    if (this.chunkX < (expandMax(this.maxX) >> 4)) {
                        this.chunkX++;
                    } else {
                        if (this.chunkZ < (expandMax(this.maxZ) >> 4)) {
                            this.chunkX = expandMin(this.minX) >> 4;
                            this.chunkZ++;
                        } else {
                            return false; //no more sections to iterate
                        }
                    }
                    // upstream: getChunk(x, z, ChunkStatus.FULL, false) (no create);
                    // 1.12.2: isChunkLoaded(x, z, false) gates World#getChunk
                    this.cachedChunk = this.world.isChunkLoaded(this.chunkX, this.chunkZ, false)
                            ? this.world.getChunk(this.chunkX, this.chunkZ) : null;
                    if (this.cachedChunk != null) {
                        this.chunkYIndex = sectionYIndex(expandMin(this.minY));
                        this.cachedChunkSection = getSection(this.cachedChunk, this.chunkYIndex);
                    }
                }
            } while (this.cachedChunk == null || this.cachedChunkSection == null || this.cachedChunkSection.isEmpty());

            this.sectionOversizedBlocks = hasChunkSectionOversizedBlocks(this.cachedChunk, this.chunkYIndex);

            int sizeExtension = this.sectionOversizedBlocks ? 1 : 0;

            this.cEndX = Math.min(this.maxX + sizeExtension, (this.chunkX << 4) + 15);
            int cEndY = Math.min(this.maxY + sizeExtension, (this.chunkYIndex << 4) + 15);
            this.cEndZ = Math.min(this.maxZ + sizeExtension, (this.chunkZ << 4) + 15);

            this.cStartX = Math.max(this.minX - sizeExtension, this.chunkX << 4);
            int cStartY = Math.max(this.minY - sizeExtension, this.chunkYIndex << 4);
            this.cStartZ = Math.max(this.minZ - sizeExtension, this.chunkZ << 4);
            this.cX = this.cStartX;
            this.cY = cStartY;
            this.cZ = cStartZ;

            this.cTotalSize = (this.cEndX - this.cStartX + 1) * (cEndY - cStartY + 1) * (this.cEndZ - this.cStartZ + 1);
        } while (this.cTotalSize == 0);
        this.cIterated = 0;

        return true;
    }

    private static int sectionYIndex(int blockY) {
        return MathHelper.clamp(blockY >> 4, 0, 15);
    }

    private static ExtendedBlockStorage getSection(Chunk chunk, int sectionIndex) {
        ExtendedBlockStorage[] sections = chunk.getBlockStorageArray();
        return sections == null ? null : sections[sectionIndex];
    }

    @Override
    public AxisAlignedBB computeNext() {
        ArrayList<AxisAlignedBB> scratch = new ArrayList<AxisAlignedBB>(4);
        while (true) {
            if (this.cIterated >= this.cTotalSize) {
                if (!this.nextSection()) {
                    break;
                }
            }

            this.cIterated++;

            final int x = this.cX;
            final int y = this.cY;
            final int z = this.cZ;

            if (this.cX < this.cEndX) {
                this.cX++;
            } else if (this.cZ < this.cEndZ) {
                this.cX = this.cStartX;
                this.cZ++;
            } else {
                this.cX = this.cStartX;
                this.cZ = this.cStartZ;
                this.cY++;
            }

            final int edgesHit = this.sectionOversizedBlocks ?
                    (x < this.minX || x > this.maxX ? 1 : 0) +
                            (y < this.minY || y > this.maxY ? 1 : 0) +
                            (z < this.minZ || z > this.maxZ ? 1 : 0) : 0;

            if (edgesHit == 3) {
                continue;
            }

            final IBlockState state = this.cachedChunkSection.get(x & 15, y & 15, z & 15);

            if (!canInteractWithBlock(state, edgesHit, this.world, this.pos)) {
                continue;
            }

            this.pos.setPos(x, y, z);

            // 1.12.2 VoxelShape replacement: vanilla itself adds the state's
            // collision boxes (already intersect-tested against this.box).
            scratch.clear();
            state.addCollisionBoxToList(this.world, this.pos, this.box, scratch, this.entity, true);

            for (int i = 0; i < scratch.size(); i++) {
                AxisAlignedBB collidedShape = scratch.get(i);
                if (collidedShape != null) {
                    if (z >= this.maxHitZ && (z > this.maxHitZ || y >= this.maxHitY && (y > this.maxHitY || x > this.maxHitX))) {
                        this.maxHitX = x;
                        this.maxHitY = y;
                        this.maxHitZ = z;
                        AxisAlignedBB previousMaxShape = this.maxShape;
                        this.maxShape = collidedShape;
                        if (previousMaxShape != null) {
                            return previousMaxShape;
                        }
                    } else {
                        return collidedShape;
                    }
                }
            }
        }

        if (!this.hideLastCollision && this.maxShape != null) {
            AxisAlignedBB previousMaxShape = this.maxShape;
            this.maxShape = null;
            return previousMaxShape;
        }

        return this.endOfData();
    }

    /**
     * Upstream: (edgesHit != 1 || state.hasLargeCollisionShape()) &&
     * (edgesHit != 2 || state.getBlock() == Blocks.MOVING_PISTON).
     * 1.12.2 has no hasLargeCollisionShape; a shape exceeding its voxel is
     * approximated by the state's bounding box sticking out of the unit cube.
     * Piston handling: Blocks.PISTON_MOVING is not registered under that
     * name in 1.12.2 (the moving-piston block is created internally);
     * BlockPistonMoving#isOpaque check kept as class test. TODO(verify)
     */
    private static boolean canInteractWithBlock(IBlockState state, int edgesHit, net.minecraft.world.IBlockAccess world, BlockPos pos) {
        return (edgesHit != 1 || hasLargeCollisionShape(state, world, pos)) && (edgesHit != 2 || isMovingPiston(state.getBlock()));
    }

    private static boolean hasLargeCollisionShape(IBlockState state, net.minecraft.world.IBlockAccess world, BlockPos pos) {
        AxisAlignedBB bb = state.getBoundingBox(world, pos);
        return bb != null && (bb.minX < 0.0D || bb.minY < 0.0D || bb.minZ < 0.0D
                || bb.maxX > 1.0D || bb.maxY > 1.0D || bb.maxZ > 1.0D);
    }

    private static boolean isMovingPiston(Block block) {
        // TODO(verify): 1.12.2 equivalent of Blocks.MOVING_PISTON
        return block != null && block.getClass().getSimpleName().equals("BlockPistonMoving");
    }

    private static int expandMin(int coord) {
        return coord - 1;
    }
    private static int expandMax(int coord) {
        return coord + 1;
    }

    /**
     * Upstream consults BlockCountingSection/BlockStateFlags.OVERSIZED_SHAPE;
     * neither exists in 1.12.2, so keep upstream's unloaded-mixin fallback:
     * assume oversized blocks may be present.
     */
    private static boolean hasChunkSectionOversizedBlocks(Chunk chunk, int chunkY) {
        return true;
    }

    public List<AxisAlignedBB> collectAll() {
        ArrayList<AxisAlignedBB> collisions = new ArrayList<AxisAlignedBB>();

        while (this.hasNext()) {
            collisions.add(this.next());
        }

        return collisions;
    }
}
