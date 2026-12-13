/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/mixin/threading/MixinDesertTempleGenerator.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.mixin.worldgen.threading;

import net.minecraft.world.gen.structure.ComponentScatteredFeaturePieces;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Dynamic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.concurrent.atomic.AtomicReferenceArray;

// 1.21 DesertPyramidPiece.hasPlacedChest -> 1.12.2 DesertPyramid.hasPlacedChest (boolean[4]).
@Mixin(ComponentScatteredFeaturePieces.DesertPyramid.class)
public abstract class MixinDesertTempleGenerator {

    @Unique
    private final AtomicReferenceArray<Boolean> superchunk$hasPlacedChestAtomic = new AtomicReferenceArray<>(new Boolean[4]);

    @Inject(method = "<init>*", at = @At("RETURN"))
    private void superchunk$onInit(CallbackInfo info) {
        for (int i = 0; i < this.superchunk$hasPlacedChestAtomic.length(); i ++) {
            if (this.superchunk$hasPlacedChestAtomic.get(i) == null) {
                this.superchunk$hasPlacedChestAtomic.set(i, false);
            }
        }
    }

    @Dynamic
    @SuppressWarnings({"InvalidInjectorMethodSignature", "RedundantSuppression"})
    @Redirect(method = "*", at = @At(value = "FIELD", target = "Lnet/minecraft/world/gen/structure/ComponentScatteredFeaturePieces$DesertPyramid;hasPlacedChest:[Z", opcode = Opcodes.GETFIELD, args = "array=set"))
    private void superchunk$redirectSetHasPlacedChest(boolean[] array, int index, boolean value) {
        this.superchunk$hasPlacedChestAtomic.compareAndSet(index, false, value);
    }

    @Dynamic
    @SuppressWarnings({"InvalidInjectorMethodSignature", "RedundantSuppression"})
    @Redirect(method = "*", at = @At(value = "FIELD", target = "Lnet/minecraft/world/gen/structure/ComponentScatteredFeaturePieces$DesertPyramid;hasPlacedChest:[Z", opcode = Opcodes.GETFIELD, args = "array=get"))
    private boolean superchunk$redirectGetHasPlacedChest(boolean[] array, int index) {
        final Boolean aBoolean = this.superchunk$hasPlacedChestAtomic.get(index);
        return aBoolean != null ? aBoolean : false;
    }

}
