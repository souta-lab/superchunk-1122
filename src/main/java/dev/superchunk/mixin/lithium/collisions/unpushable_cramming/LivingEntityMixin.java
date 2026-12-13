// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.collisions.unpushable_cramming;

import com.google.common.base.Predicate;
import com.google.common.base.Predicates;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.List;

/**
 * Transcription of upstream unpushable_cramming/LivingEntityMixin (MC 1.21).
 *
 * 1.12.2 readings: LivingEntity -> EntityLivingBase; pushEntities() ->
 * collideWithNearbyEntities(), which queries
 * World#getEntitiesInAABBexcluding(this, bbox, teamCollisionPredicate).
 * The EntitySectionStorage/ClimbingMobCachingSection fast path has no
 * 1.12.2 equivalent (see EntitySectionMixin): World#getEntitiesInAABBexcluding
 * already walks Chunk#entityLists, so the redirect keeps upstream's
 * alwaysFalse short-circuit and the PushablePredicate recognition, then
 * falls through to the vanilla query. The climbing-cache update chain
 * (lithium$SetClimbingMobCachingSectionUpdateBehavior / OnBlockCacheSet /
 * Deleted) is preserved as flag-only state; translating it into
 * Chunk#entityLists visibility flips is TODO(verify).
 */
@Mixin(EntityLivingBase.class)
public abstract class LivingEntityMixin extends Entity {

    @Unique
    boolean lithium$updateClimbingMobCachingSectionOnChange;

    public LivingEntityMixin(World world) {
        super(world);
    }

    @Redirect(
            method = "collideWithNearbyEntities",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/World;getEntitiesInAABBexcluding(Lnet/minecraft/entity/Entity;Lnet/minecraft/util/math/AxisAlignedBB;Lcom/google/common/base/Predicate;)Ljava/util/List;"
            )
    )
    private List<Entity> getOtherPushableEntities(World world, @Nullable Entity except, AxisAlignedBB box, @Nullable Predicate<? super Entity> predicate) {
        //noinspection Guava
        if (predicate == Predicates.alwaysFalse()) {
            return Collections.emptyList();
        }
        if (predicate instanceof dev.superchunk.lithium.collisions.PushablePredicate) {
            // upstream: WorldHelper.getPushableEntities(world, EntitySectionStorage, except, box, predicate)
            // 1.12.2: no EntitySectionStorage; fall through to the vanilla
            // Chunk#entityLists-backed query below. TODO(verify)
        }
        return world.getEntitiesInAABBexcluding(except, box, predicate);
    }

    @Unique
    public void lithium$SetClimbingMobCachingSectionUpdateBehavior(boolean listenForCachedBlockChanges) {
        this.lithium$updateClimbingMobCachingSectionOnChange = listenForCachedBlockChanges;
    }

    @Unique
    public void lithium$OnBlockCacheDeleted() {
        if (this.lithium$updateClimbingMobCachingSectionOnChange) {
            this.lithium$updateClimbingMobCachingSection(null);
        }
    }

    @Unique
    public void lithium$OnBlockCacheSet(net.minecraft.block.state.IBlockState newState) {
        if (this.lithium$updateClimbingMobCachingSectionOnChange) {
            this.lithium$updateClimbingMobCachingSection(newState);
        }
    }

    @Unique
    private void lithium$updateClimbingMobCachingSection(net.minecraft.block.state.IBlockState newState) {
        // upstream: EntitySectionStorage.getSection(SectionPos.asLong(blockPosition()))
        //           -> ClimbingMobCachingSection#lithium$onEntityModifiedCachedBlock(this, newState)
        // 1.12.2 equivalent storage is Chunk#entityLists (ClassInheritanceMultiMap
        // per section-Y of the entity's chunk); no caching section exists to
        // notify. TODO(verify): Chunk#entityLists-backed visibility update.
        if (this.world.getChunkProvider().getLoadedChunk(
                net.minecraft.util.math.MathHelper.floor(this.posX) >> 4,
                net.minecraft.util.math.MathHelper.floor(this.posZ) >> 4) == null) {
            this.lithium$updateClimbingMobCachingSectionOnChange = false;
        }
    }
}
