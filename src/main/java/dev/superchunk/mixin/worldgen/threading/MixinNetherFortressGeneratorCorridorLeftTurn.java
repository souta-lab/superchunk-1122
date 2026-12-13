/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/mixin/threading/MixinNetherFortressGeneratorCorridorLeftTurn.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.mixin.worldgen.threading;

import dev.superchunk.worldgen.threading.asm.MakeVolatile;
import net.minecraft.world.gen.structure.StructureNetherBridgePieces;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

// 1.21 CastleSmallCorridorLeftTurnPiece.isNeedingChest -> 1.12.2 Corridor.chest.
// NOTE: the 1.12.2 piece-to-1.21 correspondence for the small castle corridors is
// by field shape (the only two NetherBridge pieces carrying a mutable chest flag);
// verify which of Corridor/Corridor2 is the left/right turn at integration time.
@Mixin(StructureNetherBridgePieces.Corridor.class)
public class MixinNetherFortressGeneratorCorridorLeftTurn {

    @MakeVolatile
    @Shadow private boolean chest;

}
