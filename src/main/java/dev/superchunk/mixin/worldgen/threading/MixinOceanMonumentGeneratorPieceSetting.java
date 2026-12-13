/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/mixin/threading/MixinOceanMonumentGeneratorPieceSetting.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.mixin.worldgen.threading;

import dev.superchunk.worldgen.threading.asm.MakeVolatile;
import net.minecraft.world.gen.structure.StructureOceanMonumentPieces;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(targets = "net.minecraft.world.gen.structure.StructureOceanMonumentPieces$RoomDefinition")
public class MixinOceanMonumentGeneratorPieceSetting {

    @MakeVolatile
    @Shadow boolean claimed;

    @MakeVolatile
    @Shadow boolean isSource;

    @MakeVolatile
    @Shadow private int scanIndex;

}
