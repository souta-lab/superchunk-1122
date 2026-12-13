// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.hopper;

import dev.superchunk.lithium.upstream.api.inventory.LithiumCooldownReceivingInventory;
import dev.superchunk.lithium.upstream.api.inventory.LithiumInventory;
// q-0263: SleepingBlockEntity resolves to this branch's adapted interface (dev.superchunk.lithium.blockentity),
// not the 0246 branch's DETACHED empty stub (upstream.common.block.entity): the sleeping mixins implement
// this branch's interface, so the instanceof checks below only work against it.
import dev.superchunk.lithium.blockentity.SleepingBlockEntity;
// TODO(verify): InventoryChangeListener/Tracker, ComparatorTracker, Sectioned*EntityMovementTracker and
// PlatformModCompat are transcribed by other categories (tracking / inventory-change-tracking); assumed
// packages below. Sectioned trackers rely on EntitySection which does not exist in 1.12.2 - see notes.
import dev.superchunk.lithium.upstream.common.block.entity.inventory_change_tracking.InventoryChangeListener;
import dev.superchunk.lithium.upstream.common.block.entity.inventory_change_tracking.InventoryChangeTracker;
import dev.superchunk.lithium.upstream.common.block.entity.inventory_comparator_tracking.ComparatorTracker;
import dev.superchunk.lithium.hopper.*;
import dev.superchunk.lithium.upstream.common.services.PlatformModCompat;
import dev.superchunk.lithium.upstream.common.tracking.entity.SectionedEntityMovementListener;
import dev.superchunk.lithium.upstream.common.tracking.entity.SectionedInventoryEntityMovementTracker;
import dev.superchunk.lithium.upstream.common.tracking.entity.SectionedItemEntityMovementTracker;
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
 *        facing-change invalidation moved to a TODO inject on update() (see below)
 *  - worldPosition/level                                -> TileEntity.pos / world fields
 *  - sleeping (SleepingBlockEntity)                     -> other category; EntitySection-based
 *        trackers (SectionedItemEntityMovementTracker etc.) have NO 1.12.2 equivalent: 1.12.2 movement
 *        tracking is Chunk entity lists without sections. Entity-inventory and item-entity fast paths
 *        therefore fall back to vanilla scans (getSourceInventory / getCaptureItems) with TODO(verify);
 *        the upstream tracker logic is preserved in comments in init*Tracker methods.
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

        // TODO(verify): NO 1.12.2 EQUIVALENT for SectionedInventoryEntityMovementTracker (EntitySection
        // absent). Upstream: consult tracker, shortcut to null when unchanged since last failed search,
        // else pick a random tracked inventory entity from the box above. 1.12.2 fallback: vanilla scan.
        return getSourceInventory(hopper);
    }

    /**
     * Optimized transfer-out, replacing TileEntityHopper#transferItemsOut()'s loop (upstream injected
     * into ejectItems before the isFullContainer call). Vanilla fallback is taken for non-optimized
     * inventories by not cancelling.
     * TODO(verify): injection point (HEAD of transferItemsOut, cancellable).
     */
    @Inject(method = "transferItemsOut", at = @At("HEAD"), cancellable = true, require = 0)
    private void superchunk$lithiumInsert(CallbackInfoReturnable<Boolean> cir) {
        TileEntityHopper hopperBlockEntity = (TileEntityHopper) (Object) this;
        IInventory insertInventory = this.getInventoryForHopperTransfer();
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
     * TODO(verify): injection point.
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
    // private instance getInventoryForHopperTransfer(), shadowed above and used by lithiumInsert.

    // item-entity collection: upstream redirected getItemsAtAndAbove in suckInItems with a
    // SectionedItemEntityMovementTracker. NO 1.12.2 EQUIVALENT tracker (no EntitySection); the
    // redirect below therefore delegates to vanilla getCaptureItems. Original logic preserved:
    //   if tracker unchanged since attemptTime (or was empty and own modCount unchanged) return emptyList;
    //   else mark attempt, return tracker.getEntities(collectItemEntityBox).
    @Redirect(method = "pullItems", at = @At(value = "INVOKE", target = "Lnet/minecraft/tileentity/TileEntityHopper;getCaptureItems(Lnet/minecraft/world/World;DDD)Ljava/util/List;"), require = 0)
    private static List<EntityItem> superchunk$lithiumGetInputItemEntities(World world, double x, double y, double z) {
        // TODO(verify): wire SectionedItemEntityMovementTracker equivalent when the tracking
        // category lands; vanilla scan meanwhile.
        return TileEntityHopper.getCaptureItems(world, x, y, z);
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
        blockInventory = TileEntityHopper.getInventoryAtPosition(world, extractBlockPos.getX(), extractBlockPos.getY(), extractBlockPos.getZ()); // TODO(verify): replaces upstream getBlockContainer; 1.12.2 has no Block#getContainer (BlockChest#getContainer is chest-only)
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
        blockInventory = TileEntityHopper.getInventoryAtPosition(world, insertBlockPos.getX(), insertBlockPos.getY(), insertBlockPos.getZ()); // TODO(verify): see above
        blockInventory = HopperHelper.replaceDoubleInventory(blockInventory);
        this.cacheInsertBlockInventory(blockInventory);
        return blockInventory;
    }

    public IInventory getInsertInventory(World world) {
        IInventory blockInventory = this.getInsertBlockInventory(world);
        if (blockInventory != null) {
            return blockInventory;
        }
        // TODO(verify): NO 1.12.2 equivalent for SectionedInventoryEntityMovementTracker; upstream
        // consulted insertInventoryEntityTracker (unchanged-since shortcut, random pick from box).
        // 1.12.2 fallback: vanilla getInventoryForHopperTransfer() entity scan.
        return this.getInventoryForHopperTransfer();
    }

    private void initCollectItemEntityTracker() {
        // upstream: inputBox = getSuckAabb().move(worldPosition); tracker = SectionedItemEntityMovementTracker.registerAt(serverLevel, inputBox, ItemEntity.class)
        // 1.12.2 getCaptureItems scans getEntitiesWithinAABB directly; box kept for a future tracker port.
        BlockPos p = this.getPos();
        AxisAlignedBB inputBox = new AxisAlignedBB(p.getX() - 0.5D, p.getY() + 0.5D, p.getZ() - 0.5D, p.getX() + 1.5D, p.getY() + 1.5D, p.getZ() + 1.5D);
        this.collectItemEntityBox = inputBox;
        this.collectItemEntityAttemptTime = Long.MIN_VALUE;
    }

    private void initExtractInventoryTracker(World world) {
        BlockPos pos = this.getPos().up();
        this.extractInventoryEntityBox = new AxisAlignedBB(pos.getX(), pos.getY(), pos.getZ(), pos.getX() + 1, pos.getY() + 1, pos.getZ() + 1);
        this.extractInventoryEntityFailedSearchTime = Long.MIN_VALUE;
    }

    private void initInsertInventoryTracker(World world) {
        BlockPos pos = this.getPos().offset(this.lithium$facing());
        this.insertInventoryEntityBox = new AxisAlignedBB(pos.getX(), pos.getY(), pos.getZ(), pos.getX() + 1, pos.getY() + 1, pos.getZ() + 1);
        this.insertInventoryEntityFailedSearchTime = Long.MIN_VALUE;
    }

    // upstream: @Inject setBlockState HEAD - invalidate caches when facing changes.
    // 1.12.2 TileEntity has no setBlockState; closest is checking facing in update() HEAD.
    // TODO(verify): injection point (update HEAD, facing-change detection vs cached facing).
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
        // upstream unregistered insertInventoryEntityTracker on ServerLevel; NO 1.12.2 tracker (TODO above)
        if (this.insertInventoryEntityTracker != null) {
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
            this.extractInventoryEntityTracker = null;
            this.extractInventoryEntityBox = null;
            this.extractInventoryEntityFailedSearchTime = 0L;
        }
        if (this.collectItemEntityTracker != null) {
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
    // TODO(verify): injection point.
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
                        // TODO(verify): adapt PlatformModCompat to 1.12.2 semantics.
                        if (PlatformModCompat.INSTANCE.canHopperInteractWithApiBlockInventory((TileEntityHopper) (Object) this, this.world.getBlockState(this.getPos()), true)) {
                            return;
                        }
                        listenToExtractEntities = true;
                        BlockPos blockPos = this.getPos().up();
                        IBlockState blockState = this.world.getBlockState(blockPos);
                        // upstream: !isCollisionShapeFullBlock || block tagged DOES_NOT_BLOCK_HOPPERS
                        if (!blockState.isBlockNormalCube() || false) { // TODO(verify): DOES_NOT_BLOCK_HOPPERS tag has no 1.12.2 equivalent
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
                        return;
                    }
                    this.insertInventoryEntityTracker.listenToEntityMovementOnce(this);
                }
                if (listenToExtractEntities) {
                    if (this.extractInventoryEntityTracker == null) {
                        return;
                    }
                    this.extractInventoryEntityTracker.listenToEntityMovementOnce(this);
                }
                if (listenToItemEntities) {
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
