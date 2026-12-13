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

    @MakeVolatile
    @Shadow private StructureOceanMonumentPieces.RoomDefinition sourceRoom;

    @MakeVolatile
    @Shadow private StructureOceanMonumentPieces.RoomDefinition coreRoom;

}
