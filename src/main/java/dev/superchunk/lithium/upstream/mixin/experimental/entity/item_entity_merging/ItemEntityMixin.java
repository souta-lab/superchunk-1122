// DETACHED (q-0246 adaptation): 1.12.2 に ItemEntity#mergeWithNeighbours / EntitySectionStorage / AbortableIterationConsumer が存在しない (相当は searchForOtherItemsNearby + World#getEntitiesWithinAABB)ため切り離し。元の 1.21 転写コードは git commit 101c1eb に残っている。
package dev.superchunk.lithium.upstream.mixin.experimental.entity.item_entity_merging;

public abstract class ItemEntityMixin {
}
