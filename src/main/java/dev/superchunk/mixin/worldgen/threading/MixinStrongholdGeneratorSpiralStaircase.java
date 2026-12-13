/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/mixin/threading/MixinStrongholdGeneratorSpiralStaircase.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.mixin.worldgen.threading;

import dev.superchunk.worldgen.threading.IStrongholdGenerator;
import net.minecraft.world.gen.structure.StructureStrongholdPieces;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

// 1.21 StairsDown.addChildren (yarn fillOpenings) -> 1.12.2 Stairs.buildComponent:
// writes the STATIC strongComponentType (forcing the next piece) - routed to the same
// per-thread slot MixinStrongholdGenerator's picker reads.
@Mixin(StructureStrongholdPieces.Stairs.class)
public class MixinStrongholdGeneratorSpiralStaircase {

    @Redirect(method = "buildComponent", at = @At(value = "FIELD", target = "Lnet/minecraft/world/gen/structure/StructureStrongholdPieces;strongComponentType:Ljava/lang/Class;", opcode = Opcodes.PUTSTATIC), require = 0)
    private void superchunk$redirectSetImposedPiece(Class<? extends StructureStrongholdPieces.Stronghold> value) {
        IStrongholdGenerator.Holder.INSTANCE.superchunk$getActivePieceTypeThreadLocal().set(value);
    }

}
