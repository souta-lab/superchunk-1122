/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/mixin/threading/MixinNetherFortressGeneratorPiece.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.mixin.worldgen.threading;

import dev.superchunk.worldgen.threading.XPieceDataExtension;
import net.minecraft.world.gen.structure.StructureNetherBridgePieces;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Redirect;

// 1.21 NetherBridgePiece -> 1.12.2 Piece (base class). Upstream redirects target
// updatePieceWeight/generatePiece; 1.12.2 Piece has generatePiece (weight sampling
// lives there) - updatePieceWeight has no 1.12.2 counterpart method.
@Mixin(targets = "net.minecraft.world.gen.structure.StructureNetherBridgePieces$Piece")
public class MixinNetherFortressGeneratorPiece {

    @Redirect(method = {"generatePiece"}, at = @At(value = "FIELD", target = "Lnet/minecraft/world/gen/structure/StructureNetherBridgePieces$PieceWeight;placeCount:I", opcode = Opcodes.GETFIELD))
    private int superchunk$redirectGetPieceDataGeneratedCount(@Coerce Object pieceData) {
        return ((XPieceDataExtension) pieceData).superchunk$getGeneratedCountThreadLocal().get();
    }

    @Redirect(method = "generatePiece", at = @At(value = "FIELD", target = "Lnet/minecraft/world/gen/structure/StructureNetherBridgePieces$PieceWeight;placeCount:I", opcode = Opcodes.PUTFIELD))
    private void superchunk$redirectIncrementPieceDataGeneratedCount(@Coerce Object pieceData, int value) {
        ((XPieceDataExtension) pieceData).superchunk$getGeneratedCountThreadLocal().set(value);
    }

}
