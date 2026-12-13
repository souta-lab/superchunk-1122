// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.lithium.hopper;

import net.minecraft.tileentity.TileEntity;

/**
 * Pattern of comparator updates that the given inventory is sending when a hopper
 * unsuccessfully attempts to take items from it. This pattern is independent from
 * the hopper, given that it fails to take items.
 * Background: A hopper trying to take items will take one item out of each slot and
 * put it back right after. Some types of inventories will send comparator updates
 * every time a hopper does that. Multiple consecutive comparator updates
 * are not distinguishable from a single one and can therefore be omitted.
 * A hopper failing to take items can be predicted by testing whether the inventory
 * modification counter ({@link LithiumStackList}) of the hopper or the inventory above
 * have changed since just before the previous attempt to take items.
 * Decrementing and immediately incrementing the signal strength of an inventory
 * cannot be distinguished from setting the signal strength to 0 temporarily.
 * 1.12.2 mapping: BlockEntity -> TileEntity, setChanged() -> markDirty().
 */
public enum ComparatorUpdatePattern {
    NO_UPDATE {
        @Override
        public ComparatorUpdatePattern thenUpdate() {
            return UPDATE;
        }

        @Override
        public ComparatorUpdatePattern thenDecrementUpdateIncrementUpdate() {
            return DECREMENT_UPDATE_INCREMENT_UPDATE;
        }
    },
    UPDATE {
        @Override
        public void apply(TileEntity tileEntity, LithiumStackList stackList) {
            tileEntity.markDirty();
        }

        @Override
        public ComparatorUpdatePattern thenDecrementUpdateIncrementUpdate() {
            return UPDATE_DECREMENT_UPDATE_INCREMENT_UPDATE;
        }
    },
    DECREMENT_UPDATE_INCREMENT_UPDATE {
        @Override
        public void apply(TileEntity tileEntity, LithiumStackList stackList) {
            stackList.setReducedSignalStrengthOverride();
            tileEntity.markDirty();
            stackList.clearSignalStrengthOverride();
            tileEntity.markDirty();
        }

        @Override
        public boolean isChainable() {
            return false;
        }
    },
    UPDATE_DECREMENT_UPDATE_INCREMENT_UPDATE {
        @Override
        public void apply(TileEntity tileEntity, LithiumStackList stackList) {
            tileEntity.markDirty();
            stackList.setReducedSignalStrengthOverride();
            tileEntity.markDirty();
            stackList.clearSignalStrengthOverride();
            tileEntity.markDirty();
        }

        @Override
        public boolean isChainable() {
            return false;
        }
    };

    public void apply(TileEntity tileEntity, LithiumStackList stackList) {
    }

    public ComparatorUpdatePattern thenUpdate() {
        return this;
    }

    public ComparatorUpdatePattern thenDecrementUpdateIncrementUpdate() {
        return this;
    }

    public boolean isChainable() {
        return true;
    }
}
