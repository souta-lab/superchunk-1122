/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/mixin/threading/MixinWoodlandMansionGeneratorGenerationPiece.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.mixin.worldgen.threading;

import dev.superchunk.worldgen.threading.asm.MakeVolatile;
import net.minecraft.util.Rotation;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/**
 * 1.21 PlacementData (GenerationPiece) fields -> 1.12.2 PlacementData:
 * rotation (net.minecraft.util.Rotation), position, wallType - same names/shapes.
 * String target: the 1.12.2 inner class is package-private.
 */
@Mixin(targets = "net.minecraft.world.gen.structure.WoodlandMansionPieces$PlacementData")
public class MixinWoodlandMansionGeneratorGenerationPiece {

    @MakeVolatile
    @Shadow public Rotation rotation;

    @MakeVolatile
    @Shadow public BlockPos position;

    @MakeVolatile
    @Shadow public String wallType;

}
