/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/mixin/threading/MixinJungleTempleGenerator.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.mixin.worldgen.threading;

import net.minecraft.world.gen.structure.ComponentScatteredFeaturePieces;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Dynamic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.concurrent.atomic.AtomicBoolean;

// 1.21 JungleTemplePiece -> 1.12.2 JunglePyramid; placedMainChest/placedHiddenChest/
// placedTrap1/placedTrap2 names unchanged.
@Mixin(ComponentScatteredFeaturePieces.JunglePyramid.class)
public class MixinJungleTempleGenerator {

    @Unique
    private final AtomicBoolean superchunk$placedMainChestAtomic = new AtomicBoolean();
    @Unique
    private final AtomicBoolean superchunk$placedHiddenChestAtomic = new AtomicBoolean();
    @Unique
    private final AtomicBoolean superchunk$placedTrap1Atomic = new AtomicBoolean();
    @Unique
    private final AtomicBoolean superchunk$placedTrap2Atomic = new AtomicBoolean();

    @Dynamic
    @Redirect(method = "*", at = @At(value = "FIELD", target = "Lnet/minecraft/world/gen/structure/ComponentScatteredFeaturePieces$JunglePyramid;placedMainChest:Z", opcode = Opcodes.PUTFIELD))
    private void superchunk$redirectSetPlacedMainChest(ComponentScatteredFeaturePieces.JunglePyramid jungleTempleGenerator, boolean value) {
        this.superchunk$placedMainChestAtomic.compareAndSet(false, value);
    }

    @Dynamic
    @Redirect(method = "*", at = @At(value = "FIELD", target = "Lnet/minecraft/world/gen/structure/ComponentScatteredFeaturePieces$JunglePyramid;placedMainChest:Z", opcode = Opcodes.GETFIELD))
    private boolean superchunk$redirectGetPlacedMainChest(ComponentScatteredFeaturePieces.JunglePyramid jungleTempleGenerator) {
        return this.superchunk$placedMainChestAtomic.get();
    }

    @Dynamic
    @Redirect(method = "*", at = @At(value = "FIELD", target = "Lnet/minecraft/world/gen/structure/ComponentScatteredFeaturePieces$JunglePyramid;placedHiddenChest:Z", opcode = Opcodes.PUTFIELD))
    private void superchunk$redirectSetHiddenChest(ComponentScatteredFeaturePieces.JunglePyramid jungleTempleGenerator, boolean value) {
        this.superchunk$placedHiddenChestAtomic.compareAndSet(false, value);
    }

    @Dynamic
    @Redirect(method = "*", at = @At(value = "FIELD", target = "Lnet/minecraft/world/gen/structure/ComponentScatteredFeaturePieces$JunglePyramid;placedHiddenChest:Z", opcode = Opcodes.GETFIELD))
    private boolean superchunk$redirectGetHiddenChest(ComponentScatteredFeaturePieces.JunglePyramid jungleTempleGenerator) {
        return this.superchunk$placedHiddenChestAtomic.get();
    }

    @Dynamic
    @Redirect(method = "*", at = @At(value = "FIELD", target = "Lnet/minecraft/world/gen/structure/ComponentScatteredFeaturePieces$JunglePyramid;placedTrap1:Z", opcode = Opcodes.PUTFIELD))
    private void superchunk$redirectSetPlacedTrap1(ComponentScatteredFeaturePieces.JunglePyramid jungleTempleGenerator, boolean value) {
        this.superchunk$placedTrap1Atomic.compareAndSet(false, value);
    }

    @Dynamic
    @Redirect(method = "*", at = @At(value = "FIELD", target = "Lnet/minecraft/world/gen/structure/ComponentScatteredFeaturePieces$JunglePyramid;placedTrap1:Z", opcode = Opcodes.GETFIELD))
    private boolean superchunk$redirectGetPlacedTrap1(ComponentScatteredFeaturePieces.JunglePyramid jungleTempleGenerator) {
        return this.superchunk$placedTrap1Atomic.get();
    }

    @Dynamic
    @Redirect(method = "*", at = @At(value = "FIELD", target = "Lnet/minecraft/world/gen/structure/ComponentScatteredFeaturePieces$JunglePyramid;placedTrap2:Z", opcode = Opcodes.PUTFIELD))
    private void superchunk$redirectSetPlacedTrap2(ComponentScatteredFeaturePieces.JunglePyramid jungleTempleGenerator, boolean value) {
        this.superchunk$placedTrap2Atomic.compareAndSet(false, value);
    }

    @Dynamic
    @Redirect(method = "*", at = @At(value = "FIELD", target = "Lnet/minecraft/world/gen/structure/ComponentScatteredFeaturePieces$JunglePyramid;placedTrap2:Z", opcode = Opcodes.GETFIELD))
    private boolean superchunk$redirectGetPlacedTrap2(ComponentScatteredFeaturePieces.JunglePyramid jungleTempleGenerator) {
        return this.superchunk$placedTrap2Atomic.get();
    }

}
