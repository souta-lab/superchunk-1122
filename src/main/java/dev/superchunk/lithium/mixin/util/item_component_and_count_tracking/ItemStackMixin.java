// q-superchunk-port-0290 / q-superchunk-port-0289 (1.12.2 adaptation):
// Ported the count-tracking ChangePublisher<ItemStack> half of upstream Lithium's ItemStackMixin
// (original 1.21 code in git commit 101c1eb). The 1.21 PatchedDataComponentMap / DataComponents
// subscription has no 1.12.2 equivalent and is omitted; in 1.12.2, ItemStack#grow and #shrink
// both delegate to ItemStack#setCount(int), making setCount the single count-mutation site.
package dev.superchunk.lithium.mixin.util.item_component_and_count_tracking;

import dev.superchunk.lithium.common.util.change_tracking.ChangePublisher;
import dev.superchunk.lithium.common.util.change_tracking.ChangeSubscriber;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemStack.class)
public abstract class ItemStackMixin implements ChangePublisher<ItemStack> {

    @Shadow
    private int stackSize;

    @Shadow
    public abstract boolean isEmpty();

    @Unique
    private ChangeSubscriber<ItemStack> subscriber;

    @Unique
    private int subscriberData;

    @Override
    public void lithium$subscribe(ChangeSubscriber<ItemStack> subscriber, int subscriberData) {
        if (this.isEmpty()) {
            throw new IllegalStateException("Cannot subscribe to an empty ItemStack!");
        }

        this.subscriber = ChangeSubscriber.combine(this.subscriber, this.subscriberData, subscriber, subscriberData);
        if (this.subscriber instanceof ChangeSubscriber.Multi<?>) {
            this.subscriberData = 0;
        } else {
            this.subscriberData = subscriberData;
        }
    }

    @Override
    public int lithium$unsubscribe(ChangeSubscriber<ItemStack> subscriber) {
        if (this.isEmpty()) {
            throw new IllegalStateException("Cannot unsubscribe from an empty ItemStack!");
        }

        int retval = ChangeSubscriber.dataOf(this.subscriber, subscriber, this.subscriberData);
        this.subscriberData = ChangeSubscriber.dataWithout(this.subscriber, subscriber, this.subscriberData);
        this.subscriber = ChangeSubscriber.without(this.subscriber, subscriber);
        return retval;
    }

    @Override
    public void lithium$unsubscribeWithData(ChangeSubscriber<ItemStack> subscriber, int subscriberData) {
        if (this.isEmpty()) {
            throw new IllegalStateException("Cannot unsubscribe from an empty ItemStack!");
        }

        this.subscriberData = ChangeSubscriber.dataWithout(this.subscriber, subscriber, this.subscriberData, subscriberData, true);
        this.subscriber = ChangeSubscriber.without(this.subscriber, subscriber, subscriberData, true);
    }

    @Override
    public boolean lithium$isSubscribedWithData(ChangeSubscriber<ItemStack> subscriber, int subscriberData) {
        if (this.isEmpty()) {
            throw new IllegalStateException("Cannot be subscribed to an empty ItemStack!");
        }

        return ChangeSubscriber.containsSubscriber(this.subscriber, this.subscriberData, subscriber, subscriberData);
    }

    @Inject(method = "setCount(I)V", at = @At("HEAD"))
    private void beforeChangeCount(int size, CallbackInfo ci) {
        if (size != this.stackSize) {
            if (this.subscriber instanceof ChangeSubscriber.CountChangeSubscriber) {
                @SuppressWarnings("unchecked")
                ChangeSubscriber.CountChangeSubscriber<ItemStack> countChangeSubscriber =
                        (ChangeSubscriber.CountChangeSubscriber<ItemStack>) this.subscriber;
                countChangeSubscriber.lithium$notifyCount((ItemStack) (Object) this, this.subscriberData, size);
            }

            if (size <= 0 && this.subscriber != null) {
                this.subscriber.lithium$forceUnsubscribe((ItemStack) (Object) this, this.subscriberData);
                this.subscriber = null;
                this.subscriberData = 0;
            }
        }
    }
}
