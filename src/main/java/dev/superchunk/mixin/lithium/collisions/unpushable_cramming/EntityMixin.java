// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.collisions.unpushable_cramming;

import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Transcription of upstream unpushable_cramming/EntityMixin (MC 1.21),
 * which implements BlockCachingEntity by mirroring vanilla's cached
 * inBlockState.
 *
 * 1.12.2 reading: Entity has no inBlockState field / getInBlockState()
 * (that cache is 1.21-only); the feet block is recomputed on demand
 * (EntityLivingBase#isOnLadder reads
 * world.getBlockState(new BlockPos(posX, bbox.minY, posZ))). The cache
 * field and lithium$ callbacks are therefore kept here as mixin-local
 * state, with upstream's three injections mapped onto the nearest 1.12.2
 * hooks: position change -> Entity#setPosition (upstream setPosRaw),
 * per-tick invalidation -> Entity#onEntityUpdate HEAD (upstream baseTick
 * before isPassenger). The BlockCachingEntity interface itself (upstream
 * common/entity/pushable) is not part of this category; its methods are
 * kept as plain lithium$ methods. TODO(verify): injection points.
 */
@Mixin(Entity.class)
public abstract class EntityMixin {

    @Unique
    private IBlockState lithium$cachedFeetBlockState;

    // TODO(verify): injection point. Upstream:
    //   @Inject(method="setPosRaw(DDD)V", at=@At(INVOKE SectionPos#blockToSectionCoord, BEFORE))
    //   onPositionChanged -> lithium$OnBlockCacheDeleted()
    @Inject(method = "setPosition", at = @At("HEAD"))
    private void lithium$onPositionChanged(double x, double y, double z, CallbackInfo ci) {
        this.lithium$OnBlockCacheDeleted();
    }

    // TODO(verify): injection point. Upstream:
    //   @Inject(method="baseTick()V", at=@At(INVOKE Entity#isPassenger()Z, BEFORE))
    //   onBaseTick -> lithium$OnBlockCacheDeleted()
    @Inject(method = "onEntityUpdate", at = @At("HEAD"))
    private void lithium$onBaseTick(CallbackInfo ci) {
        this.lithium$OnBlockCacheDeleted();
    }

    // TODO(verify): injection point. Upstream caches after
    // Level#getBlockState inside Entity#getInBlockState (INVOKE_ASSIGN):
    //   onBlockCached -> lithium$OnBlockCacheSet(this.inBlockState)
    // 1.12.2 has no getInBlockState; the set-side hook is left unhooked and
    // callers populate the cache via lithium$setCachedFeetBlockState.

    @Unique
    public void lithium$OnBlockCacheDeleted() {
        if (this.lithium$cachedFeetBlockState != null) {
            this.lithium$cachedFeetBlockState = null;
            this.lithium$onCachedBlockInvalidated();
        }
    }

    @Unique
    public void lithium$OnBlockCacheSet(IBlockState newState) {
        this.lithium$cachedFeetBlockState = newState;
        this.lithium$onCachedBlockChanged(newState);
    }

    /** No-op unless a subclass mixin (LivingEntityMixin) tracks section updates. */
    @Unique
    protected void lithium$onCachedBlockInvalidated() {
    }

    @Unique
    protected void lithium$onCachedBlockChanged(IBlockState newState) {
    }

    @Unique
    public IBlockState lithium$getCachedFeetBlockState() {
        return this.lithium$cachedFeetBlockState;
    }

    @Unique
    public void lithium$setCachedFeetBlockState(IBlockState state) {
        this.lithium$cachedFeetBlockState = state;
    }

    /** 1.12.2 feet-block lookup, the body upstream's getInBlockState cache stands in for. */
    @Unique
    protected IBlockState lithium$feetBlockState(Entity entity) {
        return entity.world.getBlockState(new BlockPos(
                net.minecraft.util.math.MathHelper.floor(entity.posX),
                net.minecraft.util.math.MathHelper.floor(entity.getEntityBoundingBox().minY),
                net.minecraft.util.math.MathHelper.floor(entity.posZ)));
    }
}
