package dev.superchunk.lithium.upstream.mixin.alloc.nbt;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTBase;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;

/**
 * Use {@link Object2ObjectOpenHashMap} instead of a HashMap to reduce NBT
 * memory consumption and improve iteration speed.
 *
 * <p>1.12.2 adaptation: NBTTagCompound has no Map-taking constructor and no
 * separate loader inner class; the backing map is the {@code tagMap} field
 * initialized inline, replaced here at the end of the (implicit) constructor.
 * The 1.21 nested {@code CompoundTag$1#loadCompound} target does not exist in
 * 1.12.2 and is dropped.
 */
@Mixin(NBTTagCompound.class)
public abstract class CompoundTagMixin {

    /** Expected entries for a new compound: sized for the typical compound (1-6 entries). */
    private static final int SMALL_COMPOUND = 4;

    @Mutable
    @Shadow
    @Final
    private Map<String, NBTBase> tagMap;

    @Inject(method = "<init>()V", at = @At("RETURN"))
    private void useFasterCollection(CallbackInfo ci) {
        this.tagMap = new Object2ObjectOpenHashMap<>(SMALL_COMPOUND);
    }

    /**
     * @reason Use faster collection
     * @author Maity
     */
    @Overwrite
    public NBTTagCompound copy() {
        NBTTagCompound copy = new NBTTagCompound();
        for (Map.Entry<String, NBTBase> entry : this.tagMap.entrySet()) {
            copy.setTag(entry.getKey(), entry.getValue().copy());
        }
        return copy;
    }
}
