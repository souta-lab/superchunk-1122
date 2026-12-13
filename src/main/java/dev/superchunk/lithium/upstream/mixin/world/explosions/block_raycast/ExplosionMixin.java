package dev.superchunk.lithium.upstream.mixin.world.explosions.block_raycast;

import dev.superchunk.lithium.upstream.common.util.Pos;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.entity.Entity;
import net.minecraft.world.DimensionType;
import net.minecraft.world.World;
import net.minecraft.world.Explosion;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Random;

/**
 * Optimizations for Explosions: Reduce allocations and getChunk/getBlockState calls
 * Original implementation by
 * @author Jellyquid
 * Slight performance and mod compatibility improvements by
 * @author 2No2Name
 *
 * <p>1.12.2 adaptation: Explosion#explode() is Explosion#doExplosionA(), the
 * 1.21 ExplosionDamageCalculator does not exist (resistance/destruction checks
 * are inlined via Entity#getExplosionResistance / canExplosionDestroyBlock,
 * exactly as vanilla 1.12.2 does), FluidState checks become Blocks.AIR checks,
 * and the End-portal air guard uses World#provider DimensionType.THE_END.
 * The @ModifyConstant ordinal targets the innermost {@code l < 16} loop bound
 * in 1.12.2 doExplosionA (bipush 16 occurrences in order: local {@code int i},
 * j-loop, k-loop, l-loop), skipping vanilla's ray loop so the null set from
 * skipNewHashSet is never touched; collectBlocks does the real raycast.
 */
@Mixin(Explosion.class)
public abstract class ExplosionMixin {
    @Shadow
    @Final
    private float size;

    @Shadow
    @Final
    private double x;

    @Shadow
    @Final
    private double y;

    @Shadow
    @Final
    private double z;

    @Shadow
    @Final
    private World world;

    @Shadow
    @Final
    private Entity exploder;

    @Shadow
    @Final
    private boolean causesFire;

    // The cached mutable block position used during block traversal.
    private final BlockPos.MutableBlockPos cachedPos = new BlockPos.MutableBlockPos();

    // The chunk coordinate of the most recently stepped through block.
    private int prevChunkX = Integer.MIN_VALUE;
    private int prevChunkZ = Integer.MIN_VALUE;

    // The chunk belonging to prevChunkPos.
    private Chunk prevChunk;

    /**
     * Whether the explosion cares about air blocks. If false, air blocks do not have to be added to the set of destroyed blocks.
     * Skipping air blocks reduces the number of BlockPos allocations, shuffling and getBlockState calls in {@link Explosion#doExplosionA()}
     */
    private boolean explodeAirBlocks;

    private int bottomY;
    private int topY;

    @Inject(
            method = "<init>(Lnet/minecraft/world/World;Lnet/minecraft/entity/Entity;DDDFZZ)V",
            at = @At("TAIL")
    )
    private void init(World world, Entity entity, double x, double y, double z, float power, boolean createFire, boolean damagesTerrain, CallbackInfo ci) {
        this.bottomY = 0;
        this.topY = 256;

        boolean explodeAir = this.causesFire; // air blocks are only relevant for the explosion when fire should be created inside them
        if (!explodeAir && this.world.provider.getDimensionType() == DimensionType.THE_END) {
            float overestimatedExplosionRange = (8 + (int) (6f * this.size));
            int endPortalX = 0;
            int endPortalZ = 0;
            if (overestimatedExplosionRange > Math.abs(this.x - endPortalX) && overestimatedExplosionRange > Math.abs(this.z - endPortalZ)) {
                explodeAir = true;
                // exploding air works around accidentally fixing vanilla bug: an explosion cancelling the dragon fight start can destroy the newly placed end portal
            }
        }
        this.explodeAirBlocks = explodeAir;
    }

    @Redirect(
            method = "doExplosionA()V",
            at = @At(value = "INVOKE", target = "Lcom/google/common/collect/Sets;newHashSet()Ljava/util/HashSet;", remap = false)
    )
    public HashSet<BlockPos> skipNewHashSet() {
        return null;
    }

    @ModifyConstant(
            method = "doExplosionA()V",
            constant = @Constant(intValue = 16, ordinal = 3)
    )
    public int skipLoop(int prevValue) {
        return 0;
    }

    /**
     * @author JellySquid
     */
    @Redirect(method = "doExplosionA()V",
            at = @At(value = "INVOKE", target = "Ljava/util/List;addAll(Ljava/util/Collection;)Z"))
    public boolean collectBlocks(List<BlockPos> affectedBlocks, Collection<BlockPos> collection) {
        // Using integer encoding for the block positions provides a massive speedup and prevents us from needing to
        // allocate a block position for every step we make along each ray, eliminating essentially all the memory
        // allocations of this function. The overhead of packing block positions into integer format is negligible
        // compared to a memory allocation and associated overhead of hashing real objects in a set.
        final LongOpenHashSet touched = new LongOpenHashSet(0);

        final Random random = this.world.rand;

        // Explosions work by casting many rays through the world from the origin of the explosion
        for (int rayX = 0; rayX < 16; ++rayX) {
            boolean xPlane = rayX == 0 || rayX == 15;
            double vecX = (((float) rayX / 15.0F) * 2.0F) - 1.0F;

            for (int rayY = 0; rayY < 16; ++rayY) {
                boolean yPlane = rayY == 0 || rayY == 15;
                double vecY = (((float) rayY / 15.0F) * 2.0F) - 1.0F;

                for (int rayZ = 0; rayZ < 16; ++rayZ) {
                    boolean zPlane = rayZ == 0 || rayZ == 15;

                    // We only fire rays from the surface of our origin volume
                    if (xPlane || yPlane || zPlane) {
                        double vecZ = (((float) rayZ / 15.0F) * 2.0F) - 1.0F;

                        this.performRayCast(random, vecX, vecY, vecZ, touched);
                    }
                }
            }
        }

        // We can now iterate back over the set of positions we modified and re-build BlockPos objects from them
        // This will only allocate as many objects as there are in the set, where otherwise we would allocate them
        // each step of a every ray. (BlockPos.fromLong is the 1.12.2 name for 1.21's BlockPos.of.)
        LongIterator it = touched.iterator();

        boolean added = false;
        while (it.hasNext()) {
            added |= affectedBlocks.add(BlockPos.fromLong(it.nextLong()));
        }
        return added;
    }

    @Unique
    private void performRayCast(Random random, double vecX, double vecY, double vecZ, LongOpenHashSet touched) {
        double dist = Math.sqrt((vecX * vecX) + (vecY * vecY) + (vecZ * vecZ));

        double normX = (vecX / dist) * 0.3D;
        double normY = (vecY / dist) * 0.3D;
        double normZ = (vecZ / dist) * 0.3D;

        float strength = this.size * (0.7F + (random.nextFloat() * 0.6F));

        double stepX = this.x;
        double stepY = this.y;
        double stepZ = this.z;

        int prevX = Integer.MIN_VALUE;
        int prevY = Integer.MIN_VALUE;
        int prevZ = Integer.MIN_VALUE;

        float prevResistance = 0.0F;

        int boundMinY = this.bottomY;
        int boundMaxY = this.topY;

        // Step through the ray until it is finally stopped
        while (strength > 0.0F) {
            int blockX = MathHelper.floor(stepX);
            int blockY = MathHelper.floor(stepY);
            int blockZ = MathHelper.floor(stepZ);

            float resistance;

            // Check whether we have actually moved into a new block this step. Due to how rays are stepped through,
            // over-sampling of the same block positions will occur. Changing this behaviour would introduce differences in
            // aliasing and sampling, which is unacceptable for our purposes. As a band-aid, we can simply re-use the
            // previous result and get a decent boost.
            if (prevX != blockX || prevY != blockY || prevZ != blockZ) {
                if (blockY < boundMinY || blockY >= boundMaxY || blockX < -30000000 || blockZ < -30000000 || blockX >= 30000000 || blockZ >= 30000000) {
                    return;
                }
                //The coordinates are within the world bounds, so we can safely traverse the block
                resistance = this.traverseBlock(strength, blockX, blockY, blockZ, touched);

                prevX = blockX;
                prevY = blockY;
                prevZ = blockZ;

                prevResistance = resistance;
            } else {
                resistance = prevResistance;
            }

            strength -= resistance;
            // Apply a constant fall-off
            strength -= 0.22500001F;

            stepX += normX;
            stepY += normY;
            stepZ += normZ;
        }
    }

    /**
     * Called for every step made by a ray being cast by an explosion.
     *
     * @param strength The strength of the ray during this step
     * @param blockX   The x-coordinate of the block the ray is inside of
     * @param blockY   The y-coordinate of the block the ray is inside of
     * @param blockZ   The z-coordinate of the block the ray is inside of
     * @return The resistance of the current block space to the ray
     */
    @Unique
    private float traverseBlock(float strength, int blockX, int blockY, int blockZ, LongOpenHashSet touched) {
        BlockPos pos = this.cachedPos.setPos(blockX, blockY, blockZ);

        int chunkX = Pos.ChunkCoord.fromBlockCoord(blockX);
        int chunkZ = Pos.ChunkCoord.fromBlockCoord(blockZ);

        // Avoid calling into the chunk manager as much as possible through managing chunks locally
        if (this.prevChunkX != chunkX || this.prevChunkZ != chunkZ) {
            this.prevChunk = this.world.getChunk(chunkX, chunkZ);

            this.prevChunkX = chunkX;
            this.prevChunkZ = chunkZ;
        }

        final Chunk chunk = this.prevChunk;

        IBlockState blockState = Blocks.AIR.getDefaultState();
        float totalResistance = 0.0F;

        // If the chunk is missing or out of bounds, assume that it is air
        if (chunk != null) {
            // We operate directly on chunk sections to avoid interacting with BlockPos and to squeeze out as much
            // performance as possible here. NULL_BLOCK_STORAGE is null in 1.12.2.
            int sectionIndex = Pos.SectionYIndex.fromBlockCoord(this.world, blockY);
            ExtendedBlockStorage[] storages = chunk.getBlockStorageArray();
            ExtendedBlockStorage section = (sectionIndex >= 0 && sectionIndex < storages.length) ? storages[sectionIndex] : null;

            // If the section doesn't exist or it's empty, assume that the block is air
            if (section != null && !section.isEmpty()) {
                // Retrieve the block state from the chunk section directly to avoid associated overhead
                blockState = section.get(blockX & 15, blockY & 15, blockZ & 15);

                // If the block state is air, it cannot have any kind of resistance, so just leave
                if (blockState.getBlock() != Blocks.AIR) {
                    // Get the explosion resistance like vanilla 1.12.2 (inlined; there is no damage calculator)
                    totalResistance = this.exploder != null
                            ? this.exploder.getExplosionResistance((Explosion) (Object) this, this.world, pos, blockState)
                            : blockState.getBlock().getExplosionResistance(this.world, pos, null, (Explosion) (Object) this);
                }
            }
        }

        // Calculate how much this block will resist an explosion's ray
        totalResistance = (totalResistance + 0.3F) * 0.3F;
        if (blockState.getBlock() == Blocks.AIR) {
            // Vanilla only subtracts resistance for non-air blocks; air contributes
            // fall-off only, which performRayCast applies itself.
            totalResistance = 0.0F;
        }

        // Check if this ray is still strong enough to break blocks, and if so, add this position to the set
        // of positions to destroy
        float reducedStrength = strength - totalResistance;
        if (reducedStrength > 0.0F && (this.explodeAirBlocks || blockState.getBlock() != Blocks.AIR)) {
            if (this.exploder == null || this.exploder.canExplosionDestroyBlock((Explosion) (Object) this, this.world, pos, blockState, reducedStrength)) {
                touched.add(pos.toLong());
            }
        }

        return totalResistance;
    }

}
