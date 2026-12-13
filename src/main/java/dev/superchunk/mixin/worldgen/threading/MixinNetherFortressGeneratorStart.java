/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/mixin/threading/MixinNetherFortressGeneratorStart.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.mixin.worldgen.threading;

import dev.superchunk.worldgen.threading.XPieceDataExtension;
import dev.superchunk.worldgen.threading.asm.MakeVolatile;
import net.minecraft.world.gen.structure.StructureNetherBridgePieces;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collections;
import java.util.List;

// 1.21 StartPiece.availableBridgePieces/availableCastlePieces -> 1.12.2
// Start.primaryWeights/secondaryWeights (PieceWeight[] in 1.21 lists -> arrays in
// 1.12.2 MCP: see field list primaryWeights/secondaryWeights; if they are arrays,
// Collections.synchronizedList does not apply - verify types at integration).
// 1.21 previousPiece -> 1.12.2 lastPlaced.
@Mixin(StructureNetherBridgePieces.Start.class)
public class MixinNetherFortressGeneratorStart {

    // Generic element type is StructureNetherBridgePieces.PieceWeight, which is
    // package-private in 1.12.2 and cannot be named from this package; the erased
    // descriptor (Ljava/util/List;) matches vanilla exactly (census 2026-12-13).
    @Shadow public List primaryWeights;
    @Shadow public List secondaryWeights;

    // Vanilla type is StructureNetherBridgePieces.PieceWeight (package-private,
    // cannot be named from this package). The Object-typed @Shadow that stood
    // here fails mixin attach at runtime (descriptor mismatch: @Shadow field
    // field_74970_a was not located; integration stage-3 run, 2026-12-13), so
    // the shadow is removed and lastPlaced does NOT get the @MakeVolatile
    // treatment. Restoring it requires declaring the mixin inside the vanilla
    // package (net.minecraft.world.gen.structure) under its own config.

    @Redirect(method = "<init>(Ljava/util/Random;II)V", at = @At(value = "FIELD", target = "Lnet/minecraft/world/gen/structure/StructureNetherBridgePieces$PieceWeight;placeCount:I", opcode = Opcodes.PUTFIELD), require = 0)
    private void superchunk$redirectSetPieceDataGeneratedCount(@Coerce Object pieceData, int value) {
        if (value == 0) {
            ((XPieceDataExtension) pieceData).superchunk$getGeneratedCountThreadLocal().remove();
        } else {
            ((XPieceDataExtension) pieceData).superchunk$getGeneratedCountThreadLocal().set(value);
        }
    }

    @Inject(method = "<init>*", at = @At("RETURN"))
    private void superchunk$onInit(CallbackInfo info) {
        this.primaryWeights = Collections.synchronizedList(this.primaryWeights);
        this.secondaryWeights = Collections.synchronizedList(this.secondaryWeights);
    }
}
