package dev.superchunk.lithium.upstream.common.entity;

import dev.superchunk.lithium.upstream.common.util.change_tracking.ChangeSubscriber;
import net.minecraft.world.item.ItemStack;

public interface EquipmentEntity {
    void lithium$onEquipmentReplaced(ItemStack oldStack, ItemStack newStack);

    interface EquipmentTrackingEntity {
        void lithium$onEquipmentChanged();
    }

    interface TickableEnchantmentTrackingEntity extends ChangeSubscriber.EnchantmentSubscriber<ItemStack> {

        void lithium$updateHasTickableEnchantments(ItemStack oldStack, ItemStack newStack);
    }
}
