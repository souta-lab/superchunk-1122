/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/mixin/threading/MixinStrongholdGeneratorPieceData.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.mixin.worldgen.threading;

import dev.superchunk.worldgen.threading.XPieceDataExtension;
import net.minecraft.world.gen.structure.StructureStrongholdPieces;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Dynamic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Redirect;

// 1.21 mojmap PieceWeight.placeCount -> 1.12.2 PieceWeight.instancesSpawned.
// In-class readers in 1.12.2 are canSpawnMoreStructures/canSpawnMoreStructuresOfType
// (there are no doPlace/isValid methods); outer-class accesses are redirected by
// MixinStrongholdGenerator.
@Mixin(targets = "net.minecraft.world.gen.structure.StructureStrongholdPieces$PieceWeight")
public class MixinStrongholdGeneratorPieceData implements XPieceDataExtension {

    @Unique
    private final ThreadLocal<Integer> superchunk$generatedCountThreadLocal = ThreadLocal.withInitial(() -> 0);

    @Dynamic
    @Redirect(method = "*", at = @At(value = "FIELD", target = "Lnet/minecraft/world/gen/structure/StructureStrongholdPieces$PieceWeight;instancesSpawned:I", opcode = Opcodes.GETFIELD), require = 0)
    private int superchunk$redirectGetGeneratedCount(@Coerce Object pieceWeight) {
        return this.superchunk$generatedCountThreadLocal.get();
    }

    @SuppressWarnings("MixinAnnotationTarget")
    @Dynamic
    @Redirect(method = "*", at = @At(value = "FIELD", target = "Lnet/minecraft/world/gen/structure/StructureStrongholdPieces$PieceWeight;instancesSpawned:I", opcode = Opcodes.PUTFIELD), require = 0, expect = 0)
    private void superchunk$redirectSetGeneratedCount(@Coerce Object pieceWeight, int value) {
        if (value == 0) {
            superchunk$generatedCountThreadLocal.remove();
        } else {
            this.superchunk$generatedCountThreadLocal.set(value);
        }
    }

    @Override
    public ThreadLocal<Integer> superchunk$getGeneratedCountThreadLocal() {
        return this.superchunk$generatedCountThreadLocal;
    }
}
