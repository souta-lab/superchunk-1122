package dev.superchunk.lithium.upstream.common.entity.item;

import dev.superchunk.lithium.upstream.common.util.AbortableIterationConsumer;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.AxisAlignedBB;
import java.util.ArrayList;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * This LazyIterationConsumer collects item entities that the searching item entity can merge with.
 * The merging operation itself is NOT performed, as this would cause ConcurrentModificationException.
 * Instead, the merging operations are simulated to determine a list of item entities the merging operation
 * will be successful with.
 */
public class ItemEntityLazyIterationConsumer implements AbortableIterationConsumer<EntityItem> {
    private final ItemStack stack;
    private final AxisAlignedBB box;
    private final Predicate<EntityItem> predicate;
    private final ArrayList<EntityItem> mergeEntities;
    private final EntityItem searchingEntity;
    private int adjustedStackCount;

    public ItemEntityLazyIterationConsumer(EntityItem searchingEntity, AxisAlignedBB box, Predicate<EntityItem> predicate) {
        this.searchingEntity = searchingEntity;
        this.box = box;
        this.predicate = predicate;
        this.mergeEntities = new ArrayList<>();
        this.stack = this.searchingEntity.getItem();
        this.adjustedStackCount = this.stack.getCount();
    }

    public ArrayList<EntityItem> getMergeEntities() {
        return this.mergeEntities;
    }

    @Override
    public Continuation accept(EntityItem otherItemEntity) {
        if (!this.box.intersects(otherItemEntity.getEntityBoundingBox()) || !this.predicate.test(otherItemEntity)) {
            return Continuation.CONTINUE;
        }
        //We have to finish the iteration of the entity lists before we can start modifying or removing the entities.
        // This is why we dry-run the merging operation, and then only actually merge later.

        int receivedItemCount = predictReceivedItemCount(this.searchingEntity, this.stack, this.adjustedStackCount, otherItemEntity);
        if (receivedItemCount != 0) {
            //The item entity can be merged, so add it to the list of entities to merge with and adjust the stack count.
            this.mergeEntities.add(otherItemEntity);
            this.adjustedStackCount += receivedItemCount;

            if (this.adjustedStackCount <= 0 || this.adjustedStackCount >= this.stack.getMaxStackSize()) {
                return Continuation.ABORT;
            }
        }

        return Continuation.CONTINUE;
    }

    /**
     * This method is a copies the merging logic from EntityItem but without applying the changes.
     * Here the number of items transferred between the two item entities is calculated after
     * the two item entities have been determined to be mergeable.
     */
    private static int predictReceivedItemCount(EntityItem thisEntity, ItemStack thisStack, int adjustedStackCount, EntityItem otherEntity) {
        ItemStack otherStack;
        // 1.12.2 adaptation (q-0263): EntityItem.getOwner() is public in 1.12.2 (the
        // ItemEntityAccessor is DETACHED), and areMergable does not exist; the mergeability
        // test is items+tags equal and either stack not full, mirroring 1.12.2 merge logic.
        if (Objects.equals(thisEntity.getOwner(), otherEntity.getOwner())
                && ItemStack.areItemsEqual(thisStack, otherStack = otherEntity.getItem())
                && ItemStack.areItemStackTagsEqual(thisStack, otherStack)) {
            if (otherStack.getCount() < adjustedStackCount) {
                    return getTransferAmount(thisStack.getMaxStackSize(), adjustedStackCount, otherStack.getCount());
//                return otherStack.getCount(); //This would make sense, but vanilla actually limits the transfer to 64 items.
                // The itemEntity.canMerge call above ensures that in normal circumstances the entire stack is transferred.
                // When the stack has a custom max stack size > 64, at most 64 items are transferred.
            } else {
                    return -getTransferAmount(otherStack.getMaxStackSize(), otherStack.getCount(), adjustedStackCount);
//                return -adjustedStackCount;
            }
        }
        return 0;
    }

    /**
     * This method is a copies the merging logic from EntityItem but without applying the changes.
     * Here the number of items transferred between the two item entities is calculated.
     */
    private static int getTransferAmount(int maxCount, int targetStackCount, int sourceStackCount) {
        return Math.min(Math.min(maxCount, 64) - targetStackCount, sourceStackCount);
    }
}
