package dev.superchunk.mixin.lithium.hopper;

import dev.superchunk.lithium.api.inventory.LithiumCooldownReceivingInventory;
import dev.superchunk.lithium.api.inventory.LithiumInventory;
// q-0263: SleepingBlockEntity resolves to this branch's adapted interface (dev.superchunk.lithium.blockentity),
// not the 0246 branch's DETACHED empty stub (upstream.common.block.entity): the sleeping mixins implement
// this branch's interface, so the instanceof checks below only work against it.
import dev.superchunk.lithium.blockentity.SleepingBlockEntity;
// Note (1.12.2): InventoryChangeListener/Tracker, ComparatorTracker and PlatformModCompat are
// transcribed by other categories (inventory-change-tracking); assumed packages below.
// Sectioned*EntityMovementTracker is the adapted implementation in
// dev.superchunk.lithium.tracking.entity (q-superchunk-port-0280; Chunk entity lists
// stand in for the EntitySections 1.12.2 does not have).
import dev.superchunk.lithium.common.block.entity.inventory_change_tracking.InventoryChangeListener;
import dev.superchunk.lithium.common.block.entity.inventory_change_tracking.InventoryChangeTracker;
import dev.superchunk.lithium.common.block.entity.inventory_comparator_tracking.ComparatorTracker;
import dev.superchunk.lithium.hopper.*;
import dev.superchunk.lithium.common.services.PlatformModCompat;
import dev.superchunk.lithium.tracking.entity.EntityTrackingSupport;
import dev.superchunk.lithium.tracking.entity.SectionedInventoryEntityMovementTracker;
import dev.superchunk.lithium.tracking.entity.SectionedItemEntityMovementTracker;
import dev.superchunk.lithium.common.tracking.entity.SectionedEntityMovementListener;
import net.minecraft.block.Block;
import net.minecraft.block.BlockHopper;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.ISidedInventory;
import net.minecraft.inventory.InventoryLargeChest;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityHopper;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 1.12.2 mapping notes (TileEntityHopper owns suck-in/transfer/cooldown itself in update()):
 *  - HopperBlockEntity#suckInItems(Level,Hopper)        -> TileEntityHopper#pullItems(IHopper) (static)
 *  - HopperBlockEntity#ejectItems(Level,BlockPos,HopperBlockEntity)
 *        -> TileEntityHopper#transferItemsOut() (private instance); getAttachedContainer ->
 *           getInventoryForHopperTransfer() (private instance, Forge-aware)
 *  - tryMoveItems(...) inventoryFull()/isEmpty()        -> updateHopper()'s isFull() / isInventoryEmpty()
 *        private instance calls, redirected to LithiumStackList counters
 *  - getSourceContainer(level,hopper,pos,state)         -> TileEntityHopper#getSourceInventory(IHopper) (static)
 *  - getBlockContainer(level,pos,state)                 -> TileEntityHopper#getInventoryAtPosition(world,x,y,z)
 *        (1.12.2 Block has no getContainer hook; BlockChest#getContainer is chest-only)
 *  - getItemsAtAndAbove(level,hopper)                   -> TileEntityHopper#getCaptureItems(World,x,y,z)
 *  - isOnCooldown/setCooldown(int)                     -> isOnTransferCooldown/setTransferCooldown(int)
 *  - tickedGameTime                                     -> TileEntityHopper.tickedGameTime (shadowed)
 *  - facing field                                       -> BlockHopper.getFacing(getBlockMetadata())
 *  - setBlockState(state)                               -> no 1.12.2 TileEntity equivalent-method;
 *        facing-change invalidation is handled by the inject on update() HEAD below
 *        (superchunk$invalidateOnFacingChange, which compares against
 *        superchunk$lastSeenFacing and calls invalidateCachedData())
 *  - worldPosition/level                                -> TileEntity.pos / world fields
 *  - sleeping (SleepingBlockEntity)                     -> other category; the EntitySection-based
 *        trackers (SectionedItemEntityMovementTracker etc.) are adapted in
 *        q-superchunk-port-0280 to the 1.12.2 seats that do exist: Chunk entity lists
 *        (chunk + Y slice as the section) fed by Chunk#addEntity / removeEntityAtIndex,
 *        World#updateEntityWithOptionalForce and Entity#setLocationAndAngles hooks
 *        (dev.superchunk.lithium.tracking.entity). Entity-inventory and item-entity
 *        fast paths consult those trackers and fall back to vanilla scans whenever
 *        tracking is inactive (config off / CubicChunks stand-down).
 */
@Mixin(value = TileEntityHopper.class, priority = 950)
public abstract class HopperBlockEntityMixin extends TileEntity implements UpdateReceiver, LithiumInventory, InventoryChangeListener, SectionedEntityMovementListener {

    @Shadow
    protected abstract boolean isOnTransferCooldown();

    @Shadow
    protected abstract void setTransferCooldown(int cooldown);

    @Shadow
    private long tickedGameTime;

    @Shadow
    private IInventory getInventoryForHopperTransfer() {
        return null; // shadow body never runs
    }

    @Shadow
    private static IInventory getSourceInventory(net.minecraft.tileentity.IHopper hopper) {
        return null; // shadow body never runs
    }

    @Shadow
    private static boolean canExtractItemFromSlot(IInventory inventoryIn, ItemStack stack, int index, EnumFacing side) {
        return false; // shadow body never runs
    }

    // 1.12.2 TileEntityHopper has no `facing` field; derive from block metadata (upstream shadowed field).
    private EnumFacing lithium$facing() {
        return BlockHopper.getFacing(this.getBlockMetadata());
    }

    private long myModCountAtLastInsert, myModCountAtLastExtract, myModCountAtLastItemCollect;

    private HopperCachingState.BlockInventory insertionMode = HopperCachingState.BlockInventory.UNKNOWN;
    private HopperCachingState.BlockInventory extractionMode = HopperCachingState.BlockInventory.UNKNOWN;

    @Nullable
    private IInventory insertBlockInventory, extractBlockInventory;

    @Nullable
    private LithiumInventory insertInventory, extractInventory;
    @Nullable
    private LithiumStackList insertStackList, extractStackList;
    private long insertStackListModCount, extractStackListModCount;

    private SectionedItemEntityMovementTracker<EntityItem> collectItemEntityTracker;
    private boolean collectItemEntityTrackerWasEmpty;
    private AxisAlignedBB collectItemEntityBox;
    private long collectItemEntityAttemptTime;

    private SectionedInventoryEntityMovementTracker<IInventory> extractInventoryEntityTracker;
    private AxisAlignedBB extractInventoryEntityBox;
    private long extractInventoryEntityFailedSearchTime;

    private SectionedInventoryEntityMovementTracker<IInventory> insertInventoryEntityTracker;
    private AxisAlignedBB insertInventoryEntityBox;
    private long insertInventoryEntityFailedSearchTime;

    private boolean shouldCheckSleep;

    // 1.12.2 Forge: TileEntityHopper#pullItems invokes VanillaInventoryCodeHooks.extractHook(hopper)
    // before getSourceInventory(hopper). When the block above is empty or a vanilla/Lithium inventory,
    // extractHook scans all slots via InvWrapper and returns Boolean.FALSE, completely bypassing
    // Lithium's extract cache and preventing checkSleepingConditions() from ever seeing an
    // extractionMode. Skip extractHook for empty/LithiumInventory above; keep it for modded IItemHandler.
    @Redirect(
        method = "pullItems",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraftforge/items/VanillaInventoryCodeHooks;extractHook(Lnet/minecraft/tileentity/IHopper;)Ljava/lang/Boolean;",
            remap = false
        ),
        require = 0
    )
    private static Boolean superchunk$skipExtractHookForLithium(net.minecraft.tileentity.IHopper hopper) {
        if (!(hopper instanceof HopperBlockEntityMixin)) {
            return net.minecraftforge.items.VanillaInventoryCodeHooks.extractHook(hopper);
        }
        HopperBlockEntityMixin h = (HopperBlockEntityMixin) hopper;
        if (h.extractionMode != HopperCachingState.BlockInventory.UNKNOWN) {
            return null;
        }
        World world = hopper.getWorld();
        if (world != null) {
            BlockPos up = new BlockPos(hopper.getXPos(), hopper.getYPos(), hopper.getZPos()).up();
            TileEntity te = world.getTileEntity(up);
            if (te == null || te instanceof LithiumInventory) {
                return null;
            }
        }
        return net.minecraftforge.items.VanillaInventoryCodeHooks.extractHook(hopper);
    }

    // ---- extract inventory resolution (upstream @Redirect of getSourceContainer in suckInItems) ----
    @Redirect(method = "pullItems", at = @At(value = "INVOKE", target = "Lnet/minecraft/tileentity/TileEntityHopper;getSourceInventory(Lnet/minecraft/tileentity/IHopper;)Lnet/minecraft/inventory/IInventory;"), require = 0)
    private static IInventory superchunk$getExtractInventory(net.minecraft.tileentity.IHopper hopper) {
        if (!(hopper instanceof HopperBlockEntityMixin)) {
            return getSourceInventory(hopper); //Hopper Minecarts do not cache Inventories
        }
        HopperBlockEntityMixin hopperBlockEntity = (HopperBlockEntityMixin) hopper;
        World world = hopper.getWorld();
        BlockPos extractBlockPos = new BlockPos(hopper.getXPos(), hopper.getYPos(), hopper.getZPos()).up();
        IBlockState extractBlockState = world.getBlockState(extractBlockPos);

        IInventory blockInventory = hopperBlockEntity.getExtractBlockInventory(world, extractBlockPos, extractBlockState);
        if (blockInventory != null) {
            return blockInventory;
        }

        // q-superchunk-port-0280: entity half via the adapted
        // SectionedInventoryEntityMovementTracker (see the helper below).
        return hopperBlockEntity.superchunk$getExtractEntityInventory(world);
    }

    /**
     * Entity half of extract resolution: upstream's tracker logic verbatim
     * (shortcut to null when unchanged since the last failed search, the
     * failed-search watermark advancing to tickedGameTime on shortcut and
     * on empty results, random pick among tracked inventory entities, and
     * lithium-inventory caching of the pick so the optimized extract loop
     * can change-count it). Falls back to the full vanilla scan whenever
     * tracking is inactive (config off / CubicChunks stand-down).
     */
    private IInventory superchunk$getExtractEntityInventory(World world) {
        if (world.isRemote) {
            return getSourceInventory((net.minecraft.tileentity.IHopper) (Object) this);
        }
        if (this.extractInventoryEntityTracker == null) {
            this.initExtractInventoryTracker(world);
        }
        SectionedInventoryEntityMovementTracker<IInventory> tracker = this.extractInventoryEntityTracker;
        if (tracker == null) {
            return getSourceInventory((net.minecraft.tileentity.IHopper) (Object) this);
        }
        if (tracker.isUnchangedSince(this.extractInventoryEntityFailedSearchTime)) {
            this.extractInventoryEntityFailedSearchTime = this.tickedGameTime;
            return null;
        }
        this.extractInventoryEntityFailedSearchTime = Long.MIN_VALUE;
        this.shouldCheckSleep = false;

        List<IInventory> entities = tracker.getEntities();
        if (entities.isEmpty()) {
            this.extractInventoryEntityFailedSearchTime = this.tickedGameTime;
            //only set unchanged when no entity present. this allows shortcutting this case
            //shortcutting the entity present case requires checking its change counter
            return null;
        }
        IInventory inventory = entities.get(world.rand.nextInt(entities.size()));
        if (inventory instanceof LithiumInventory optimizedInventory) {
            LithiumStackList extractInventoryStackList = InventoryHelper.getLithiumStackList(optimizedInventory);
            if (inventory != this.extractInventory || this.extractStackList != extractInventoryStackList) {
                //not caching the inventory (NO_BLOCK_INVENTORY prevents it)
                //make change counting on the entity inventory possible, without caching it as block inventory
                this.cacheExtractLithiumInventory(optimizedInventory);
            }
        }
        return inventory;
    }

    /**
     * Optimized transfer-out, replacing TileEntityHopper#transferItemsOut()'s loop (upstream injected
     * into ejectItems before the isFullContainer call). Vanilla fallback is taken for non-optimized
     * inventories by not cancelling.
     * Note (1.12.2): injection point (HEAD of transferItemsOut, cancellable).
     */
    @Inject(method = "transferItemsOut", at = @At("HEAD"), cancellable = true, require = 0)
    private void superchunk$lithiumInsert(CallbackInfoReturnable<Boolean> cir) {
        TileEntityHopper hopperBlockEntity = (TileEntityHopper) (Object) this;
        // q-superchunk-port-0280: resolve through getInsertInventory (cached
        // block inventory + insert entity tracker) instead of the raw vanilla
        // getter, so the insert tracker is on the production path.
        IInventory insertInventory = this.getInsertInventory(this.getWorld());
        if (insertInventory == null || this instanceof ISidedInventory) {
            return; //call the vanilla code to allow other mods inject features
        }
        HopperBlockEntityMixin hopperMixin = this;

        LithiumStackList hopperStackList = InventoryHelper.getLithiumStackList(hopperMixin);
        if (hopperMixin.insertInventory == insertInventory && hopperStackList.getModCount() == hopperMixin.myModCountAtLastInsert) {
            if (hopperMixin.insertStackList != null && hopperMixin.insertStackList.getModCount() == hopperMixin.insertStackListModCount) {
                cir.setReturnValue(false);
                return;
            }
        }

        boolean insertInventoryWasEmptyHopperNotDisabled = insertInventory instanceof HopperBlockEntityMixin &&
                !((HopperBlockEntityMixin) insertInventory).isOnTransferCooldown() && hopperMixin.insertStackList != null &&
                hopperMixin.insertStackList.getOccupiedSlots() == 0;

        boolean insertInventoryHandlesModdedCooldown = insertInventory instanceof LithiumCooldownReceivingInventory &&
                ((LithiumCooldownReceivingInventory) insertInventory).canReceiveTransferCooldown() &&
                        hopperMixin.insertStackList != null ?
                        hopperMixin.insertStackList.getOccupiedSlots() == 0 :
                        insertInventory.isEmpty();

        if (!(hopperMixin.insertInventory == insertInventory && hopperMixin.insertStackList.getFullSlots() == hopperMixin.insertStackList.size())) {
            EnumFacing fromDirection = hopperMixin.lithium$facing().getOpposite();
            int size = hopperStackList.size();
            for (int i = 0; i < size; ++i) {
                ItemStack transferStack = hopperStackList.get(i);
                if (!transferStack.isEmpty()) {
                    boolean transferSuccess = HopperHelper.tryMoveSingleItem(insertInventory, transferStack, fromDirection);
                    if (transferSuccess) {
                        if (insertInventoryWasEmptyHopperNotDisabled) {
                            HopperBlockEntityMixin receivingHopper = (HopperBlockEntityMixin) insertInventory;
                            int k = 8;
                            if (receivingHopper.tickedGameTime >= hopperMixin.tickedGameTime) {
                                k = 7;
                            }
                            receivingHopper.setTransferCooldown(k);
                        }
                        if (insertInventory instanceof LithiumCooldownReceivingInventory && insertInventoryHandlesModdedCooldown) {
                            ((LithiumCooldownReceivingInventory) insertInventory).setTransferCooldown(hopperMixin.tickedGameTime);
                        }
                        insertInventory.markDirty();
                        cir.setReturnValue(true);
                        return;
                    }
                }
            }
        }
        hopperMixin.myModCountAtLastInsert = hopperStackList.getModCount();
        if (hopperMixin.insertStackList != null) {
            hopperMixin.insertStackListModCount = hopperMixin.insertStackList.getModCount();
        }
        cir.setReturnValue(false);
    }

    /**
     * Optimized pull from the inventory above (upstream injected into suckInItems after Direction.DOWN,
     * cancelling with its own loop). 1.12.2: inject into pullItems after getSourceInventory resolves;
     * signature has no locals capture, so `from` is re-resolved via the cached extract inventory.
     * Note (1.12.2): injection point.
     */
    @Inject(method = "pullItems", at = @At(value = "INVOKE", target = "Lnet/minecraft/tileentity/TileEntityHopper;getSourceInventory(Lnet/minecraft/tileentity/IHopper;)Lnet/minecraft/inventory/IInventory;", shift = At.Shift.AFTER), cancellable = true, require = 0)
    private static void superchunk$lithiumExtract(net.minecraft.tileentity.IHopper to, CallbackInfoReturnable<Boolean> cir) {
        if (!(to instanceof HopperBlockEntityMixin)) {
            return; //optimizations not implemented for hopper minecarts
        }
        HopperBlockEntityMixin hopperBlockEntity = (HopperBlockEntityMixin) to;
        IInventory from = hopperBlockEntity.extractInventory;
        if (from == null || hopperBlockEntity.extractStackList == null) {
            return; //from inventory is not an optimized inventory, vanilla fallback
        }
        World world = to.getWorld();

        LithiumStackList hopperStackList = InventoryHelper.getLithiumStackList(hopperBlockEntity);
        LithiumStackList fromStackList = hopperBlockEntity.extractStackList;

        if (hopperStackList.getModCount() == hopperBlockEntity.myModCountAtLastExtract) {
            if (fromStackList.getModCount() == hopperBlockEntity.extractStackListModCount) {
                if (!(from instanceof ComparatorTracker) || ((ComparatorTracker) from).lithium$hasAnyComparatorNearby()) {
                    fromStackList.runComparatorUpdatePatternOnFailedExtract(fromStackList, from);
                }
                cir.setReturnValue(false);
                return;
            }
        }

        int[] availableSlots = from instanceof ISidedInventory ? ((ISidedInventory) from).getSlotsForFace(EnumFacing.DOWN) : null;
        int fromSize = availableSlots != null ? availableSlots.length : from.getSizeInventory();
        for (int i = 0; i < fromSize; i++) {
            int fromSlot = availableSlots != null ? availableSlots[i] : i;
            ItemStack itemStack = fromStackList.get(fromSlot);
            if (!itemStack.isEmpty() && canExtractItemFromSlot(from, itemStack, fromSlot, EnumFacing.DOWN)) {
                ItemStack takenItem = from.decrStackSize(fromSlot, 1);
                boolean transferSuccess = HopperHelper.tryMoveSingleItem((IInventory) (Object) to, takenItem, null);
                if (transferSuccess) {
                    ((TileEntity) to).markDirty();
                    from.markDirty();
                    cir.setReturnValue(true);
                    return;
                }
                ItemStack restoredStack = fromStackList.get(fromSlot);
                if (restoredStack.isEmpty()) {
                    restoredStack = takenItem;
                } else {
                    restoredStack.grow(1);
                }
                from.setInventorySlotContents(fromSlot, restoredStack);
            }
        }
        hopperBlockEntity.myModCountAtLastExtract = hopperStackList.getModCount();
        hopperBlockEntity.extractStackListModCount = fromStackList.getModCount();
        cir.setReturnValue(false);
    }

    @Redirect(method = "updateHopper", at = @At(value = "INVOKE", target = "Lnet/minecraft/tileentity/TileEntityHopper;isFull()Z"), require = 0)
    private boolean superchunk$lithiumHopperIsFull(TileEntityHopper hopperBlockEntity) {
        LithiumStackList lithiumStackList = InventoryHelper.getLithiumStackList((HopperBlockEntityMixin) (Object) hopperBlockEntity);
        return lithiumStackList.getFullSlots() == lithiumStackList.size();
    }

    @Redirect(method = "updateHopper", at = @At(value = "INVOKE", target = "Lnet/minecraft/tileentity/TileEntityHopper;isInventoryEmpty()Z"), require = 0)
    private boolean superchunk$lithiumHopperIsEmpty(TileEntityHopper hopperBlockEntity) {
        LithiumStackList lithiumStackList = InventoryHelper.getLithiumStackList((HopperBlockEntityMixin) (Object) hopperBlockEntity);
        return lithiumStackList.getOccupiedSlots() == 0;
    }

    @Override
    public void lithium$invalidateCacheOnNeighborUpdate(boolean fromAbove) {
        if (fromAbove) {
            if (this.extractionMode == HopperCachingState.BlockInventory.NO_BLOCK_INVENTORY || this.extractionMode == HopperCachingState.BlockInventory.BLOCK_STATE) {
                this.invalidateBlockExtractionData();
            }
        } else {
            if (this.insertionMode == HopperCachingState.BlockInventory.NO_BLOCK_INVENTORY || this.insertionMode == HopperCachingState.BlockInventory.BLOCK_STATE) {
                this.invalidateBlockInsertionData();
            }
        }
    }

    @Override
    public void lithium$invalidateCacheOnUndirectedNeighborUpdate() {
        if (this.extractionMode == HopperCachingState.BlockInventory.NO_BLOCK_INVENTORY || this.extractionMode == HopperCachingState.BlockInventory.BLOCK_STATE) {
            this.invalidateBlockExtractionData();
        }
        if (this.insertionMode == HopperCachingState.BlockInventory.NO_BLOCK_INVENTORY || this.insertionMode == HopperCachingState.BlockInventory.BLOCK_STATE) {
            this.invalidateBlockInsertionData();
        }
    }

    @Override
    public void lithium$invalidateCacheOnNeighborUpdate(EnumFacing fromDirection) {
        boolean fromAbove = fromDirection == EnumFacing.UP;
        if (fromAbove || this.lithium$facing() == fromDirection) {
            this.lithium$invalidateCacheOnNeighborUpdate(fromAbove);
        }
    }

    // upstream redirected getAttachedContainer in ejectItems; 1.12.2 transferItemsOut() calls the
    // private instance getInventoryForHopperTransfer(), shadowed above. q-superchunk-port-0280:
    // the vanilla body's own call is redirected to getInsertInventory as well, so the cached
    // block inventory and the insert entity tracker serve both the optimized inject above and
    // the vanilla fallback body (mirrors the extract side's redirect design).
    @Redirect(method = "transferItemsOut", at = @At(value = "INVOKE", target = "Lnet/minecraft/tileentity/TileEntityHopper;getInventoryForHopperTransfer()Lnet/minecraft/inventory/IInventory;"), require = 0)
    private IInventory superchunk$redirectInsertInventory(TileEntityHopper hopper) {
        return this.getInsertInventory(hopper.getWorld());
    }

    // item-entity collection: upstream redirected getItemsAtAndAbove in suckInItems with a
    // SectionedItemEntityMovementTracker. q-superchunk-port-0280 wires the adapted tracker
    // (Chunk entity lists as sections) with upstream's shortcut verbatim: skip the scan
    // when the tracker is unchanged since the last attempt AND (the last attempt found
    // nothing OR this hopper's own inventory is untouched since then, so a previously
    // un-capturable item is still un-capturable). Minecart hoppers and inactive
    // tracking keep the vanilla scan.
    @Redirect(method = "pullItems", at = @At(value = "INVOKE", target = "Lnet/minecraft/tileentity/TileEntityHopper;getCaptureItems(Lnet/minecraft/world/World;DDD)Ljava/util/List;"), require = 0)
    private static List<EntityItem> superchunk$lithiumGetInputItemEntities(World world, double x, double y, double z) {
        if (!world.isRemote) {
            TileEntity tileEntity = world.getTileEntity(new BlockPos(MathHelper.floor(x), MathHelper.floor(y), MathHelper.floor(z)));
            if (tileEntity instanceof HopperBlockEntityMixin hopperMixin) {
                return hopperMixin.superchunk$getCapturedItemEntities(world, x, y, z);
            }
        }
        return TileEntityHopper.getCaptureItems(world, x, y, z);
    }

    private List<EntityItem> superchunk$getCapturedItemEntities(World world, double x, double y, double z) {
        if (this.collectItemEntityTracker == null) {
            this.initCollectItemEntityTracker();
        }
        SectionedItemEntityMovementTracker<EntityItem> tracker = this.collectItemEntityTracker;
        if (tracker == null) {
            return TileEntityHopper.getCaptureItems(world, x, y, z);
        }
        long modCount = InventoryHelper.getLithiumStackList(this).getModCount();
        if ((this.collectItemEntityTrackerWasEmpty || this.myModCountAtLastItemCollect == modCount)
                && tracker.isUnchangedSince(this.collectItemEntityAttemptTime)) {
            this.collectItemEntityAttemptTime = this.tickedGameTime;
            return Collections.emptyList();
        }
        this.myModCountAtLastItemCollect = modCount;
        this.shouldCheckSleep = false;

        List<EntityItem> entities = tracker.getEntities();
        this.collectItemEntityAttemptTime = this.tickedGameTime;
        this.collectItemEntityTrackerWasEmpty = entities.isEmpty();
        //set unchanged so that if this extract fails and there is no other change to hoppers or items, extracting
        // items can be skipped.
        return entities;
    }

    private void cacheInsertBlockInventory(IInventory insertInventory) {
        if (insertInventory instanceof LithiumInventory) { LithiumInventory optimizedInventory = (LithiumInventory) insertInventory;
            this.cacheInsertLithiumInventory(optimizedInventory);
        } else {
            this.insertInventory = null;
            this.insertStackList = null;
            this.insertStackListModCount = 0;
        }

        if (insertInventory instanceof TileEntity || insertInventory instanceof InventoryLargeChest) {
            this.insertBlockInventory = insertInventory;
            if (insertInventory instanceof InventoryChangeTracker) {
                this.insertionMode = HopperCachingState.BlockInventory.REMOVAL_TRACKING_BLOCK_ENTITY;
                ((InventoryChangeTracker) insertInventory).listenForMajorInventoryChanges(this);
            } else {
                this.insertionMode = HopperCachingState.BlockInventory.BLOCK_ENTITY;
            }
        } else {
            if (insertInventory == null) {
                this.insertBlockInventory = null;
                this.insertionMode = HopperCachingState.BlockInventory.NO_BLOCK_INVENTORY;
            } else {
                this.insertBlockInventory = insertInventory;
                this.insertionMode = insertInventory instanceof BlockStateOnlyInventory ? HopperCachingState.BlockInventory.BLOCK_STATE : HopperCachingState.BlockInventory.UNKNOWN;
            }
        }
    }

    private void cacheInsertLithiumInventory(LithiumInventory optimizedInventory) {
        LithiumStackList insertInventoryStackList = InventoryHelper.getLithiumStackList(optimizedInventory);
        this.insertInventory = optimizedInventory;
        this.insertStackList = insertInventoryStackList;
        this.insertStackListModCount = insertInventoryStackList.getModCount() - 1;
    }

    private void cacheExtractLithiumInventory(LithiumInventory optimizedInventory) {
        LithiumStackList extractInventoryStackList = InventoryHelper.getLithiumStackList(optimizedInventory);
        this.extractInventory = optimizedInventory;
        this.extractStackList = extractInventoryStackList;
        this.extractStackListModCount = extractInventoryStackList.getModCount() - 1;
    }

    private void cacheExtractBlockInventory(IInventory extractInventory) {
        if (extractInventory instanceof LithiumInventory) { LithiumInventory optimizedInventory = (LithiumInventory) extractInventory;
            this.cacheExtractLithiumInventory(optimizedInventory);
        } else {
            this.extractInventory = null;
            this.extractStackList = null;
            this.extractStackListModCount = 0;
        }

        if (extractInventory instanceof TileEntity || extractInventory instanceof InventoryLargeChest) {
            this.extractBlockInventory = extractInventory;
            if (extractInventory instanceof InventoryChangeTracker) {
                this.extractionMode = HopperCachingState.BlockInventory.REMOVAL_TRACKING_BLOCK_ENTITY;
                ((InventoryChangeTracker) extractInventory).listenForMajorInventoryChanges(this);
            } else {
                this.extractionMode = HopperCachingState.BlockInventory.BLOCK_ENTITY;
            }
        } else {
            if (extractInventory == null) {
                this.extractBlockInventory = null;
                this.extractionMode = HopperCachingState.BlockInventory.NO_BLOCK_INVENTORY;
            } else {
                this.extractBlockInventory = extractInventory;
                this.extractionMode = extractInventory instanceof BlockStateOnlyInventory ? HopperCachingState.BlockInventory.BLOCK_STATE : HopperCachingState.BlockInventory.UNKNOWN;
            }
        }
    }

    public IInventory getExtractBlockInventory(World world, BlockPos extractBlockPos, IBlockState extractBlockState) {
        IInventory blockInventory = this.extractBlockInventory;
        if (this.extractionMode == HopperCachingState.BlockInventory.NO_BLOCK_INVENTORY) {
            return null;
        } else if (this.extractionMode == HopperCachingState.BlockInventory.BLOCK_STATE) {
            return blockInventory;
        } else if (this.extractionMode == HopperCachingState.BlockInventory.REMOVAL_TRACKING_BLOCK_ENTITY) {
            return blockInventory;
        } else if (this.extractionMode == HopperCachingState.BlockInventory.BLOCK_ENTITY) {
            TileEntity blockEntity = (TileEntity) Objects.requireNonNull(blockInventory);
            BlockPos pos = blockEntity.getPos();
            if (!blockEntity.isInvalid() && pos.equals(extractBlockPos)) {
                LithiumInventory optimizedInventory;
                if ((optimizedInventory = this.extractInventory) != null) {
                    LithiumStackList insertInventoryStackList = InventoryHelper.getLithiumStackList(optimizedInventory);
                    if (insertInventoryStackList == this.extractStackList) {
                        return (IInventory) optimizedInventory;
                    } else {
                        this.invalidateBlockExtractionData();
                    }
                } else {
                    return blockInventory;
                }
            }
        }

        //No Cached Inventory: Get like vanilla and cache. 1.12.2: Forge Block#getContainer hook.
        blockInventory = TileEntityHopper.getInventoryAtPosition(world, extractBlockPos.getX(), extractBlockPos.getY(), extractBlockPos.getZ()); // Note (1.12.2): replaces upstream getBlockContainer; 1.12.2 has no Block#getContainer (BlockChest#getContainer is chest-only)
        blockInventory = HopperHelper.replaceDoubleInventory(blockInventory);
        this.cacheExtractBlockInventory(blockInventory);
        return blockInventory;
    }

    public IInventory getInsertBlockInventory(World world) {
        IInventory blockInventory = this.insertBlockInventory;
        if (this.insertionMode == HopperCachingState.BlockInventory.NO_BLOCK_INVENTORY) {
            return null;
        } else if (this.insertionMode == HopperCachingState.BlockInventory.BLOCK_STATE) {
            return blockInventory;
        } else if (this.insertionMode == HopperCachingState.BlockInventory.REMOVAL_TRACKING_BLOCK_ENTITY) {
            return blockInventory;
        } else if (this.insertionMode == HopperCachingState.BlockInventory.BLOCK_ENTITY) {
            TileEntity blockEntity = (TileEntity) Objects.requireNonNull(blockInventory);
            BlockPos pos = blockEntity.getPos();
            EnumFacing direction = this.lithium$facing();
            BlockPos transferPos = this.getPos().offset(direction);
            if (!blockEntity.isInvalid() && pos.equals(transferPos)) {
                LithiumInventory optimizedInventory;
                if ((optimizedInventory = this.insertInventory) != null) {
                    LithiumStackList insertInventoryStackList = InventoryHelper.getLithiumStackList(optimizedInventory);
                    if (insertInventoryStackList == this.insertStackList) {
                        return (IInventory) optimizedInventory;
                    } else {
                        this.invalidateBlockInsertionData();
                    }
                } else {
                    return blockInventory;
                }
            }
        }

        EnumFacing direction = this.lithium$facing();
        BlockPos insertBlockPos = this.getPos().offset(direction);
        IBlockState blockState = world.getBlockState(insertBlockPos);
        blockInventory = TileEntityHopper.getInventoryAtPosition(world, insertBlockPos.getX(), insertBlockPos.getY(), insertBlockPos.getZ()); // Note (1.12.2): see above
        blockInventory = HopperHelper.replaceDoubleInventory(blockInventory);
        this.cacheInsertBlockInventory(blockInventory);
        return blockInventory;
    }

    public IInventory getInsertInventory(World world) {
        IInventory blockInventory = this.getInsertBlockInventory(world);
        if (blockInventory != null) {
            return blockInventory;
        }
        // q-superchunk-port-0280: entity half via the adapted
        // SectionedInventoryEntityMovementTracker, upstream's logic verbatim
        // (unchanged-since shortcut with the watermark advancing to
        // tickedGameTime, random pick, lithium-inventory caching of the
        // pick). Falls back to the vanilla getter when tracking is off.
        if (world.isRemote) {
            return this.getInventoryForHopperTransfer();
        }
        if (this.insertInventoryEntityTracker == null) {
            this.initInsertInventoryTracker(world);
        }
        SectionedInventoryEntityMovementTracker<IInventory> tracker = this.insertInventoryEntityTracker;
        if (tracker == null) {
            return this.getInventoryForHopperTransfer();
        }
        if (tracker.isUnchangedSince(this.insertInventoryEntityFailedSearchTime)) {
            this.insertInventoryEntityFailedSearchTime = this.tickedGameTime;
            return null;
        }
        this.insertInventoryEntityFailedSearchTime = Long.MIN_VALUE;
        this.shouldCheckSleep = false;

        List<IInventory> entities = tracker.getEntities();
        if (entities.isEmpty()) {
            this.insertInventoryEntityFailedSearchTime = this.tickedGameTime;
            //Remember failed entity search timestamp. This allows shortcutting if no entity movement happens.
            return null;
        }
        IInventory inventory = entities.get(world.rand.nextInt(entities.size()));
        if (inventory instanceof LithiumInventory optimizedInventory) {
            LithiumStackList insertInventoryStackList = InventoryHelper.getLithiumStackList(optimizedInventory);
            if (inventory != this.insertInventory || this.insertStackList != insertInventoryStackList) {
                this.cacheInsertLithiumInventory(optimizedInventory);
            }
        }
        return inventory;
    }

    private void initCollectItemEntityTracker() {
        // q-superchunk-port-0280: the box is vanilla's capture box, built from
        // the same IHopper position values getCaptureItems receives:
        // (x-0.5, y, z-0.5)-(x+0.5, y+1.5, z+0.5). (The transcribed box here
        // was offset by (+1, +0.5, +1) against vanilla and is corrected.)
        net.minecraft.tileentity.IHopper self = (net.minecraft.tileentity.IHopper) (Object) this;
        AxisAlignedBB inputBox = new AxisAlignedBB(self.getXPos() - 0.5D, self.getYPos(), self.getZPos() - 0.5D,
                self.getXPos() + 0.5D, self.getYPos() + 1.5D, self.getZPos() + 0.5D);
        this.collectItemEntityBox = inputBox;
        this.collectItemEntityAttemptTime = Long.MIN_VALUE;
        if (this.world != null && !this.world.isRemote && EntityTrackingSupport.isActive()) {
            this.collectItemEntityTracker = SectionedItemEntityMovementTracker.registerAt(this.world, inputBox, EntityItem.class);
        }
    }

    private void initExtractInventoryTracker(World world) {
        // q-superchunk-port-0280: vanilla's entity box for the extract side is
        // the entity half of getInventoryAtPosition(world, x, y+1, z):
        // (x-0.5, y+0.5, z-0.5)-(x+0.5, y+1.5, z+0.5) in IHopper position
        // values. Because IHopper positions are block centres (+0.5), that
        // scan box is exactly the block box of the position above, matching
        // upstream's tracker box.
        net.minecraft.tileentity.IHopper self = (net.minecraft.tileentity.IHopper) (Object) this;
        this.extractInventoryEntityBox = new AxisAlignedBB(self.getXPos() - 0.5D, self.getYPos() + 0.5D, self.getZPos() - 0.5D,
                self.getXPos() + 0.5D, self.getYPos() + 1.5D, self.getZPos() + 0.5D);
        this.extractInventoryEntityFailedSearchTime = Long.MIN_VALUE;
        if (!world.isRemote && EntityTrackingSupport.isActive()) {
            this.extractInventoryEntityTracker = SectionedInventoryEntityMovementTracker.registerAt(world, this.extractInventoryEntityBox, IInventory.class);
        }
    }

    private void initInsertInventoryTracker(World world) {
        // q-superchunk-port-0280: vanilla's entity box for the insert side is
        // the entity half of getInventoryAtPosition at the transfer position
        // (IHopper position + facing offset), i.e. that point +-0.5 on every
        // axis; as on the extract side this equals the transfer block's
        // block box, matching upstream's tracker box.
        EnumFacing facing = this.lithium$facing();
        net.minecraft.tileentity.IHopper self = (net.minecraft.tileentity.IHopper) (Object) this;
        double tx = self.getXPos() + (double) facing.getXOffset();
        double ty = self.getYPos() + (double) facing.getYOffset();
        double tz = self.getZPos() + (double) facing.getZOffset();
        this.insertInventoryEntityBox = new AxisAlignedBB(tx - 0.5D, ty - 0.5D, tz - 0.5D, tx + 0.5D, ty + 0.5D, tz + 0.5D);
        this.insertInventoryEntityFailedSearchTime = Long.MIN_VALUE;
        if (!world.isRemote && EntityTrackingSupport.isActive()) {
            this.insertInventoryEntityTracker = SectionedInventoryEntityMovementTracker.registerAt(world, this.insertInventoryEntityBox, IInventory.class);
        }
    }

    // upstream: @Inject setBlockState HEAD - invalidate caches when facing changes.
    // 1.12.2 TileEntity has no setBlockState; closest is checking facing in update() HEAD.
    // Note (1.12.2): injection point (update HEAD, facing-change detection vs cached facing).
    private EnumFacing superchunk$lastSeenFacing;

    @Inject(method = "update", at = @At("HEAD"), require = 0)
    private void superchunk$invalidateOnFacingChange(CallbackInfo ci) {
        if (this.world != null && !this.world.isRemote) {
            EnumFacing now = this.lithium$facing();
            if (this.superchunk$lastSeenFacing != null && now != this.superchunk$lastSeenFacing) {
                this.invalidateCachedData();
            }
            this.superchunk$lastSeenFacing = now;
        }
    }

    private void invalidateCachedData() {
        this.shouldCheckSleep = false;
        this.invalidateInsertionData();
        this.invalidateExtractionData();
    }

    private void invalidateInsertionData() {
        // upstream unregistered insertInventoryEntityTracker on ServerLevel;
        // q-superchunk-port-0280 does the same against the adapted tracker.
        if (this.insertInventoryEntityTracker != null) {
            this.insertInventoryEntityTracker.unRegister();
            this.insertInventoryEntityTracker = null;
            this.insertInventoryEntityBox = null;
            this.insertInventoryEntityFailedSearchTime = 0L;
        }
        this.invalidateBlockInsertionData();
    }

    private void invalidateBlockInsertionData() {
        if (this.insertionMode == HopperCachingState.BlockInventory.REMOVAL_TRACKING_BLOCK_ENTITY) {
            ((InventoryChangeTracker) this.insertBlockInventory).stopListenForMajorInventoryChanges(this);
        }
        this.insertionMode = HopperCachingState.BlockInventory.UNKNOWN;
        this.insertBlockInventory = null;
        this.insertInventory = null;
        this.insertStackList = null;
        this.insertStackListModCount = 0;
        if (this instanceof SleepingBlockEntity) { SleepingBlockEntity sleepingBlockEntity = (SleepingBlockEntity) this;
            sleepingBlockEntity.wakeUpNow();
        }
    }

    private void invalidateExtractionData() {
        if (this.extractInventoryEntityTracker != null) {
            this.extractInventoryEntityTracker.unRegister();
            this.extractInventoryEntityTracker = null;
            this.extractInventoryEntityBox = null;
            this.extractInventoryEntityFailedSearchTime = 0L;
        }
        if (this.collectItemEntityTracker != null) {
            this.collectItemEntityTracker.unRegister();
            this.collectItemEntityTracker = null;
            this.collectItemEntityBox = null;
            this.collectItemEntityTrackerWasEmpty = false;
        }
        this.invalidateBlockExtractionData();
    }

    private void invalidateBlockExtractionData() {
        if (this.extractionMode == HopperCachingState.BlockInventory.REMOVAL_TRACKING_BLOCK_ENTITY) {
            ((InventoryChangeTracker) this.extractBlockInventory).stopListenForMajorInventoryChanges(this);
        }
        this.extractionMode = HopperCachingState.BlockInventory.UNKNOWN;
        this.extractBlockInventory = null;
        this.extractInventory = null;
        this.extractStackList = null;
        this.extractStackListModCount = 0;
        if (this instanceof SleepingBlockEntity) { SleepingBlockEntity sleepingBlockEntity = (SleepingBlockEntity) this;
            sleepingBlockEntity.wakeUpNow();
        }
    }

    // upstream injected after tryMoveItems in pushItemsTick (1.21 tick entry). 1.12.2 tick entry is
    // TileEntityHopper#update() -> updateHopper(); checkSleepingConditions is invoked at updateHopper RETURN.
    // Note (1.12.2): injection point.
    @Inject(method = "updateHopper", at = @At("RETURN"), require = 0)
    private void superchunk$checkSleepingConditionsInject(CallbackInfoReturnable<Boolean> cir) {
        this.checkSleepingConditions();
    }

    private void checkSleepingConditions() {
        if (this.isOnTransferCooldown() || this.world == null) {
            return;
        }
        if (this instanceof SleepingBlockEntity) { SleepingBlockEntity thisSleepingBlockEntity = (SleepingBlockEntity) this;
            if (thisSleepingBlockEntity.isSleeping()) {
                return;
            }
            if (!this.shouldCheckSleep) {
                this.shouldCheckSleep = true;
                return;
            }
            if (this instanceof InventoryChangeTracker) { InventoryChangeTracker thisTracker = (InventoryChangeTracker) this;
                boolean listenToExtractTracker = false;
                boolean listenToInsertTracker = false;
                boolean listenToExtractEntities = false;
                boolean listenToItemEntities = false;
                boolean listenToInsertEntities = false;

                LithiumStackList thisStackList = InventoryHelper.getLithiumStackList(this);

                if (this.extractionMode != HopperCachingState.BlockInventory.BLOCK_STATE && thisStackList.getFullSlots() != thisStackList.size()) {
                    if (this.extractionMode == HopperCachingState.BlockInventory.REMOVAL_TRACKING_BLOCK_ENTITY) {
                        IInventory blockInventory = this.extractBlockInventory;
                        if (this.extractStackList != null && blockInventory instanceof InventoryChangeTracker) {
                            if (this.extractStackList.maybeSendsComparatorUpdatesOnFailedExtract() && this.extractStackList.getOccupiedSlots() != 0) {
                                if (blockInventory instanceof ComparatorTracker && !((ComparatorTracker) blockInventory).lithium$hasAnyComparatorNearby()) {
                                    listenToExtractTracker = true;
                                } else {
                                    return;
                                }
                            } else {
                                listenToExtractTracker = true;
                            }
                        } else {
                            return;
                        }
                    } else if (this.extractionMode == HopperCachingState.BlockInventory.NO_BLOCK_INVENTORY) {
                        // upstream: PlatformModCompat.canHopperInteractWithApiBlockInventory(this, hopperState, true)
                        // 1.12.2: Forge Block#getContainer hook presence is the API-block-inventory analogue.
                        // Note (1.12.2): adapt PlatformModCompat to 1.12.2 semantics.
                        if (PlatformModCompat.INSTANCE.canHopperInteractWithApiBlockInventory((TileEntityHopper) (Object) this, this.world.getBlockState(this.getPos()), true)) {
                            return;
                        }
                        listenToExtractEntities = true;
                        BlockPos blockPos = this.getPos().up();
                        IBlockState blockState = this.world.getBlockState(blockPos);
                        // upstream: !isCollisionShapeFullBlock || block tagged DOES_NOT_BLOCK_HOPPERS
                        if (!blockState.isBlockNormalCube() || false) { // Note (1.12.2): DOES_NOT_BLOCK_HOPPERS tag has no 1.12.2 equivalent
                            listenToItemEntities = true;
                        }
                    } else {
                        return;
                    }
                }
                if (this.insertionMode != HopperCachingState.BlockInventory.BLOCK_STATE && 0 < thisStackList.getOccupiedSlots()) {
                    if (this.insertionMode == HopperCachingState.BlockInventory.REMOVAL_TRACKING_BLOCK_ENTITY) {
                        IInventory blockInventory = this.insertBlockInventory;
                        if (this.insertStackList != null && blockInventory instanceof InventoryChangeTracker) {
                            listenToInsertTracker = true;
                        } else {
                            return;
                        }
                    } else if (this.insertionMode == HopperCachingState.BlockInventory.NO_BLOCK_INVENTORY) {
                        if (PlatformModCompat.INSTANCE.canHopperInteractWithApiBlockInventory((TileEntityHopper) (Object) this, this.world.getBlockState(this.getPos()), false)) {
                            return;
                        }
                        listenToInsertEntities = true;
                    } else {
                        return;
                    }
                }

                if (listenToExtractTracker) {
                    ((InventoryChangeTracker) this.extractBlockInventory).listenForContentChangesOnce(this.extractStackList, this);
                }
                if (listenToInsertTracker) {
                    ((InventoryChangeTracker) this.insertBlockInventory).listenForContentChangesOnce(this.insertStackList, this);
                }
                if (listenToInsertEntities) {
                    if (this.insertInventoryEntityTracker == null) {
                        this.initInsertInventoryTracker(this.world);
                    }
                    if (this.insertInventoryEntityTracker == null) {
                        return;
                    }
                    this.insertInventoryEntityTracker.listenToEntityMovementOnce(this);
                }
                if (listenToExtractEntities) {
                    if (this.extractInventoryEntityTracker == null) {
                        this.initExtractInventoryTracker(this.world);
                    }
                    if (this.extractInventoryEntityTracker == null) {
                        return;
                    }
                    this.extractInventoryEntityTracker.listenToEntityMovementOnce(this);
                }
                if (listenToItemEntities) {
                    if (this.collectItemEntityTracker == null) {
                        this.initCollectItemEntityTracker();
                    }
                    if (this.collectItemEntityTracker != null) {
                        this.collectItemEntityTracker.listenToEntityMovementOnce(this);
                    } else {
                        return;
                    }
                }

                thisTracker.listenForContentChangesOnce(thisStackList, this);
                thisSleepingBlockEntity.lithium$startSleeping();
            }
        }
    }

    @Override
    public void lithium$handleInventoryContentModified(IInventory inventory) {
        if (this instanceof SleepingBlockEntity) { SleepingBlockEntity sleepingBlockEntity = (SleepingBlockEntity) this;
            sleepingBlockEntity.wakeUpNow();
        }
    }

    @Override
    public void lithium$handleInventoryRemoved(IInventory inventory) {
        if (this instanceof SleepingBlockEntity) { SleepingBlockEntity sleepingBlockEntity = (SleepingBlockEntity) this;
            sleepingBlockEntity.wakeUpNow();
        }
        if (inventory == this.insertBlockInventory) {
            this.invalidateBlockInsertionData();
        }
        if (inventory == this.extractBlockInventory) {
            this.invalidateBlockExtractionData();
        }
        if (inventory == this) {
            this.invalidateCachedData();
        }
    }

    @Override
    public boolean lithium$handleComparatorAdded(IInventory inventory) {
        if (inventory == this.extractBlockInventory && this instanceof SleepingBlockEntity) { SleepingBlockEntity sleepingBlockEntity = (SleepingBlockEntity) this;
            sleepingBlockEntity.wakeUpNow();
            return true;
        }
        return false;
    }

    @Override
    public void lithium$handleEntityMovement(Class<?> category) {
        if (this instanceof SleepingBlockEntity) { SleepingBlockEntity sleepingBlockEntity = (SleepingBlockEntity) this;
            sleepingBlockEntity.wakeUpNow();
        }
    }
}
