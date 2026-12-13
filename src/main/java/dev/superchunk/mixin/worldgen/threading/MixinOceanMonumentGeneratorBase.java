/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/mixin/threading/MixinOceanMonumentGeneratorBase.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.mixin.worldgen.threading;

import dev.superchunk.worldgen.threading.asm.MakeVolatile;
import net.minecraft.world.gen.structure.StructureOceanMonumentPieces;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(StructureOceanMonumentPieces.MonumentBuilding.class)
public class MixinOceanMonumentGeneratorBase {

    // Vanilla type is StructureOceanMonumentPieces.RoomDefinition, which is
    // package-private in 1.12.2 and cannot be named from this package. The
    // Object-typed @Shadow fields that stood here (sourceRoom, coreRoom) fail
    // mixin attach at runtime (descriptor mismatch, proven on the
    // NetherFortress sibling in the integration stage-3 run, 2026-12-13), so
    // the shadows are removed and these fields do NOT get the @MakeVolatile
    // treatment. Restoring them requires declaring the mixin inside the
    // vanilla package (net.minecraft.world.gen.structure) under its own
    // config.

}
