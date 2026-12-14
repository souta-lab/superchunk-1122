package dev.superchunk.lithium.hopper;

import dev.superchunk.SuperChunkMixinPlugin;
import dev.superchunk.lithium.api.inventory.LithiumInventory;
import dev.superchunk.mixin.lithium.hopper.NonNullListAccessor;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.util.NonNullList;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Reproduction and regression tests for q-superchunk-port-0290:
 * Chest minecart (EntityMinecartContainer) ticking on a rail calls
 * Container.calcRedstoneFromInventory -> AbstractContainerMenuMixin.getFastOutputStrength ->
 * InventoryHelper.getLithiumStackList -> LithiumStackList.<init>, which previously threw
 * ClassCastException: ItemStack cannot be cast to ChangePublisher.
 */
class LithiumStackListMinecartCrashTest {

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    /** NonNullList subclass exposing NonNullListAccessor outside the Mixin runtime. */
    private static final class AccessorNonNullList extends NonNullList<ItemStack> implements NonNullListAccessor<ItemStack> {
        private final List<ItemStack> backing;

        AccessorNonNullList(int size) {
            this(createBacking(size));
        }

        private AccessorNonNullList(List<ItemStack> backing) {
            super(backing, ItemStack.EMPTY);
            this.backing = backing;
        }

        private static List<ItemStack> createBacking(int size) {
            ArrayList<ItemStack> list = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                list.add(ItemStack.EMPTY);
            }
            return list;
        }

        @Override
        public List<ItemStack> getDelegate() {
            return this.backing;
        }
    }

    /** Minimal 27-slot LithiumInventory mirroring EntityMinecartChest. */
    private static final class TestMinecartInventory implements IInventory, LithiumInventory {
        private NonNullList<ItemStack> items;

        TestMinecartInventory(int slots) {
            this.items = new AccessorNonNullList(slots);
        }

        @Override
        public NonNullList<ItemStack> getInventoryLithium() {
            return this.items;
        }

        @Override
        public void setInventoryLithium(NonNullList<ItemStack> inventory) {
            this.items = inventory;
        }

        @Override
        public int getSizeInventory() {
            return this.items.size();
        }

        @Override
        public boolean isEmpty() {
            for (ItemStack stack : this.items) {
                if (!stack.isEmpty()) {
                    return false;
                }
            }
            return true;
        }

        @Override
        public ItemStack getStackInSlot(int index) {
            return this.items.get(index);
        }

        @Override
        public ItemStack decrStackSize(int index, int count) {
            ItemStack stack = this.items.get(index);
            if (stack.isEmpty()) {
                return ItemStack.EMPTY;
            }
            return stack.splitStack(count);
        }

        @Override
        public ItemStack removeStackFromSlot(int index) {
            return this.items.set(index, ItemStack.EMPTY);
        }

        @Override
        public void setInventorySlotContents(int index, ItemStack stack) {
            this.items.set(index, stack);
        }

        @Override
        public int getInventoryStackLimit() {
            return 64;
        }

        @Override
        public void markDirty() {
        }

        @Override
        public boolean isUsableByPlayer(EntityPlayer player) {
            return true;
        }

        @Override
        public void openInventory(EntityPlayer player) {
        }

        @Override
        public void closeInventory(EntityPlayer player) {
        }

        @Override
        public boolean isItemValidForSlot(int index, ItemStack stack) {
            return true;
        }

        @Override
        public int getField(int id) {
            return 0;
        }

        @Override
        public void setField(int id, int value) {
        }

        @Override
        public int getFieldCount() {
            return 0;
        }

        @Override
        public void clear() {
            this.items.clear();
        }

        @Override
        public String getName() {
            return "test_minecart_chest";
        }

        @Override
        public boolean hasCustomName() {
            return false;
        }

        @Override
        public ITextComponent getDisplayName() {
            return new TextComponentString(getName());
        }
    }

    @Test
    void chestMinecartNonEmptyUpgradeDoesNotThrowClassCastException() {
        TestMinecartInventory minecart = new TestMinecartInventory(27);
        minecart.setInventorySlotContents(0, new ItemStack(Items.APPLE, 32));
        minecart.setInventorySlotContents(5, new ItemStack(Items.DIAMOND, 64));

        // Exact crash path from crash-2026-12-13_16.08.31-server.txt:
        // InventoryHelper.getLithiumStackList -> upgradeToLithiumStackList -> new LithiumStackList
        LithiumStackList upgraded = InventoryHelper.getLithiumStackList(minecart);
        assertSame(upgraded, minecart.getInventoryLithium());
        assertEquals(2, upgraded.getOccupiedSlots());
        assertEquals(1, upgraded.getFullSlots());

        int expectedSignal = Container.calcRedstoneFromInventory(minecart);
        assertEquals(expectedSignal, upgraded.getSignalStrength(minecart));
    }

    @Test
    void inPlaceCountMutationReflectsInSignalStrengthWithoutChangePublisher() {
        TestMinecartInventory minecart = new TestMinecartInventory(27);
        for (int i = 0; i < 27; i++) {
            minecart.setInventorySlotContents(i, new ItemStack(Items.APPLE, 64));
        }
        LithiumStackList list = InventoryHelper.getLithiumStackList(minecart);
        assertEquals(15, list.getSignalStrength(minecart));

        // Mutate counts in-place without Mixin ItemStackMixin applied:
        // fallback must recompute rather than serving a stale cached signal.
        for (int i = 0; i < 27; i++) {
            list.get(i).setCount(0);
        }
        assertEquals(0, list.getSignalStrength(minecart));
        assertEquals(Container.calcRedstoneFromInventory(minecart), list.getSignalStrength(minecart));
    }

    @Test
    void listMutationsSetChangedALotAndClearDoNotThrow() {
        TestMinecartInventory minecart = new TestMinecartInventory(9);
        minecart.setInventorySlotContents(0, new ItemStack(Items.COAL, 16));
        LithiumStackList list = InventoryHelper.getLithiumStackList(minecart);

        long mod0 = list.getModCount();
        list.set(1, new ItemStack(Items.IRON_INGOT, 64));
        assertEquals(2, list.getOccupiedSlots());
        assertEquals(1, list.getFullSlots());
        assertTrue(list.getModCount() > mod0);

        // Same-instance set path (LithiumStackList.set line 130)
        ItemStack same = list.get(1);
        list.set(1, same);

        list.changedALot();
        assertEquals(2, list.getOccupiedSlots());
        assertEquals(1, list.getFullSlots());

        list.set(0, ItemStack.EMPTY);
        assertEquals(1, list.getOccupiedSlots());

        list.clear();
        assertEquals(0, list.getOccupiedSlots());
        assertEquals(0, list.getFullSlots());
    }

    @Test
    void itemStackMixinRegisteredAndStandsDownWithLoliASM() throws Exception {
        InputStream in = LithiumStackListMinecartCrashTest.class.getResourceAsStream("/mixins.superchunk.lithium.json");
        assertNotNull(in, "mixins.superchunk.lithium.json must be on test classpath");
        String json;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            json = reader.lines().collect(Collectors.joining("\n"));
        }
        assertTrue(json.contains("\"util.item_component_and_count_tracking.ItemStackMixin\""),
                "ItemStackMixin must be registered in mixins.superchunk.lithium.json");

        SuperChunkMixinPlugin plugin = new SuperChunkMixinPlugin();
        Field hasLoliASM = SuperChunkMixinPlugin.class.getDeclaredField("hasLoliASM");
        hasLoliASM.setAccessible(true);
        hasLoliASM.setBoolean(plugin, true);

        assertTrue(plugin.shouldApplyMixin("net.minecraft.item.ItemStack",
                "dev.superchunk.lithium.mixin.util.item_component_and_count_tracking.ItemStackMixin"),
                "ItemStackMixin count tracking does not overlap LoliASM and must stay enabled");
        assertTrue(plugin.shouldApplyMixin("net.minecraft.inventory.Container",
                "dev.superchunk.mixin.lithium.hopper.AbstractContainerMenuMixin"),
                "Hopper mixins do not overlap LoliASM and must stay enabled under per-feature stand-down");
    }
}
