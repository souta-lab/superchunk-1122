package dev.superchunk.lithium.upstream.mixin.entity.equipment_tracking;

import dev.superchunk.lithium.upstream.common.entity.EquipmentEntity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// 1.12.2 adaptation: 1.21 wrapped NonNullList.set in readAdditionalSaveData and tracked the
// bodyArmorItem field. 1.12.2 EntityLiving has no bodyArmorItem field (inventoryArmor list);
// equipment changes are tracked at setItemStackToSlot plus an NBT-load snapshot compare
// (readEntityFromNBT populates inventoryHands/inventoryArmor directly via list.set).
@Mixin(EntityLiving.class)
// 1.12.2 adaptation (q-0263): the mixin AP rejects a mixin extending its own target class;
// extend the target's superclass instead (same pattern as ArmorStandMixin) and shadow the
// EntityLiving members this mixin uses.
public abstract class MobMixin extends EntityLivingBase implements EquipmentEntity {
    @org.spongepowered.asm.mixin.Shadow
    public abstract ItemStack getItemStackFromSlot(EntityEquipmentSlot slotIn);

    @Unique
    private ItemStack superchunk$prevStack;
    @Unique
    private ItemStack[] superchunk$snapshotHead;
    @Unique
    private ItemStack[] superchunk$snapshotArmor;

    protected MobMixin(World worldIn) {
        super(worldIn);
    }

    @Inject(method = "setItemStackToSlot", at = @At("HEAD"))
    private void capturePrevStack(EntityEquipmentSlot slotIn, ItemStack stack, CallbackInfo ci) {
        this.superchunk$prevStack = this.getItemStackFromSlot(slotIn);
    }

    @Inject(method = "setItemStackToSlot", at = @At("RETURN"))
    private void trackSlotChange(EntityEquipmentSlot slotIn, ItemStack stack, CallbackInfo ci) {
        ItemStack prev = this.superchunk$prevStack;
        this.superchunk$prevStack = null;
        if (prev != null && prev != stack) {
            this.superchunk$trackEquipChange(prev, stack);
        }
    }

    @Inject(method = "readEntityFromNBT", at = @At("HEAD"))
    private void snapshotEquipment(NBTTagCompound compound, CallbackInfo ci) {
        this.superchunk$snapshotHead = new ItemStack[]{this.getItemStackFromSlot(EntityEquipmentSlot.MAINHAND), this.getItemStackFromSlot(EntityEquipmentSlot.OFFHAND)};
        this.superchunk$snapshotArmor = new ItemStack[]{this.getItemStackFromSlot(EntityEquipmentSlot.HEAD), this.getItemStackFromSlot(EntityEquipmentSlot.CHEST), this.getItemStackFromSlot(EntityEquipmentSlot.LEGS), this.getItemStackFromSlot(EntityEquipmentSlot.FEET)};
    }

    @Inject(method = "readEntityFromNBT", at = @At("RETURN"))
    private void trackNbtEquipmentChanges(NBTTagCompound compound, CallbackInfo ci) {
        if (this.superchunk$snapshotHead != null) {
            EntityEquipmentSlot[] head = {EntityEquipmentSlot.MAINHAND, EntityEquipmentSlot.OFFHAND};
            for (int i = 0; i < head.length; i++) {
                ItemStack now = this.getItemStackFromSlot(head[i]);
                if (now != this.superchunk$snapshotHead[i]) {
                    this.superchunk$trackEquipChange(this.superchunk$snapshotHead[i], now);
                }
            }
            this.superchunk$snapshotHead = null;
        }
        if (this.superchunk$snapshotArmor != null) {
            EntityEquipmentSlot[] armor = {EntityEquipmentSlot.HEAD, EntityEquipmentSlot.CHEST, EntityEquipmentSlot.LEGS, EntityEquipmentSlot.FEET};
            for (int i = 0; i < armor.length; i++) {
                ItemStack now = this.getItemStackFromSlot(armor[i]);
                if (now != this.superchunk$snapshotArmor[i]) {
                    this.superchunk$trackEquipChange(this.superchunk$snapshotArmor[i], now);
                }
            }
            this.superchunk$snapshotArmor = null;
        }
    }

    @Unique
    private void superchunk$trackEquipChange(ItemStack prevStack, ItemStack newStack) {
        if (!this.world.isRemote) {
            this.lithium$onEquipmentReplaced(prevStack, newStack);
        }
    }
}
