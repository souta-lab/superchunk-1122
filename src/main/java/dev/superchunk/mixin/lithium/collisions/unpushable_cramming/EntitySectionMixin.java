// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
// NO 1.12.2 EQUIVALENT: 1.12.2 has no EntitySection/EntitySectionStorage; corresponding mechanism is Chunk#entityLists (ClassInheritanceMultiMap[] per section-Y). File kept unregistered; upstream logic preserved in comments.
package dev.superchunk.mixin.lithium.collisions.unpushable_cramming;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.world.World;

import java.util.ArrayList;

/**
 * NO EQUIVALENT mixin: upstream @Mixin(EntitySection.class) filters the
 * per-section entity storage (ClassInstanceMultiMap) down to a
 * ReferenceMaskedList of pushable entities, hiding entities cached inside
 * a climbable block. 1.12.2 has no EntitySection/EntitySectionStorage:
 * the corresponding mechanism is Chunk#entityLists
 * (ClassInheritanceMultiMap<Entity>[16], one per section-Y), walked by
 * Chunk#getEntitiesWithinAABBForEntity. Per the category instructions
 * this file is kept unregistered (no @Mixin) with the upstream logic
 * preserved below; a Chunk#entityLists-backed port would need the
 * masked-list visibility maintained on chunk entity add/remove.
 *
 * Upstream logic (preserved verbatim in substance from MC 1.21):
 *   collectPushableEntities: iterate pushableEntities (if filtering) else
 *     storage; accept entities whose bounding box intersects the query,
 *     are not spectators (1.12.2: EntityPlayer#isSpectator)/except/dragon; test the pushable predicate (side
 *     effect: may cache the feet block); after a full scan, if >=25
 *     candidates and at least half failed the predicate, start filtering.
 *   onEntityAdded/Removed: mirror into the masked list; stop filtering
 *     when the chunk status becomes inaccessible or the masked list
 *     outgrows storage (leak guard).
 *   entityPushableHeuristic(state): state == null || !state.is(CLIMBABLE).
 *
 * The adapted heuristic and collection entry point are kept as plain
 * statics below. TODO(verify): Chunk#entityLists port.
 */
public final class EntitySectionMixin {

    private EntitySectionMixin() {
    }

    /**
     * 1.12.2 reading of upstream entityPushableHeuristic:
     * BlockTags.CLIMBABLE has no tag system in 1.12.2; the climbable
     * blocks recognised by EntityLivingBase#isOnLadder are ladder and vine.
     */
    public static boolean entityPushableHeuristic(IBlockState cachedFeetBlockState) {
        return cachedFeetBlockState == null || !isClimbable(cachedFeetBlockState.getBlock());
    }

    public static boolean isClimbable(Block block) {
        return block == Blocks.LADDER || block == Blocks.VINE;
    }

    /**
     * Adapted collectPushableEntities over a Chunk#entityLists section
     * list (ClassInheritanceMultiMap iterates all entities of the chunk
     * section-Y). Upstream returns AbortableIterationConsumer.Continuation;
     * 1.12.2 has no such consumer, so the result is void + early semantics
     * documented by the caller. The dragon/spectator/predicate filtering
     * and the >=25 / half-failed filtering trigger are preserved.
     * TODO(verify): wire into World#getEntitiesInAABBexcluding /
     * Chunk#getEntitiesWithinAABBForEntity.
     */
    public static void collectPushableEntities(World world, net.minecraft.entity.Entity except, AxisAlignedBB box,
                                               com.google.common.base.Predicate<? super net.minecraft.entity.Entity> entityPushablePredicate,
                                               ArrayList<net.minecraft.entity.Entity> entities,
                                               Iterable<net.minecraft.entity.Entity> sectionEntities) {
        int i = 0;
        int j = 0;
        for (net.minecraft.entity.Entity entity : sectionEntities) {
            if (entity.getEntityBoundingBox().intersects(box) && !(entity instanceof net.minecraft.entity.player.EntityPlayer && ((net.minecraft.entity.player.EntityPlayer) entity).isSpectator()) && entity != except
                    && !(entity instanceof net.minecraft.entity.boss.EntityDragon)) {
                i++;
                if (entityPushablePredicate.apply(entity)) {
                    j++;
                    entities.add(entity);
                }
            }
        }
        // upstream: if (filtering not started && i >= 25 && i >= j*2) startFilteringPushableEntities();
        // Filtering state lives on the (nonexistent) EntitySection in 1.21;
        // here it would live on the Chunk#entityLists section. TODO(verify)
    }
}
