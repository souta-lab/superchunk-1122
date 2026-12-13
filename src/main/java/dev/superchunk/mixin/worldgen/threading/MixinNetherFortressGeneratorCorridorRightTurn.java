/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/mixin/threading/MixinNetherFortressGeneratorCorridorRightTurn.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.mixin.worldgen.threading;

import dev.superchunk.worldgen.threading.asm.MakeVolatile;
import net.minecraft.world.gen.structure.StructureNetherBridgePieces;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

// 1.21 CastleSmallCorridorRightTurnPiece.isNeedingChest -> 1.12.2 Corridor2.chest.
// See the mapping note in MixinNetherFortressGeneratorCorridorLeftTurn.
@Mixin(StructureNetherBridgePieces.Corridor2.class)
public class MixinNetherFortressGeneratorCorridorRightTurn {

    @MakeVolatile
    @Shadow private boolean chest;

}
