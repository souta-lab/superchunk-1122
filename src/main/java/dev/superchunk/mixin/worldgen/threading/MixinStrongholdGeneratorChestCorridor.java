/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/mixin/threading/MixinStrongholdGeneratorChestCorridor.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.mixin.worldgen.threading;

import dev.superchunk.worldgen.threading.asm.MakeVolatile;
import net.minecraft.world.gen.structure.StructureStrongholdPieces;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

// 1.21 hasPlacedChest -> 1.12.2 ChestCorridor.hasMadeChest.
@Mixin(StructureStrongholdPieces.ChestCorridor.class)
public class MixinStrongholdGeneratorChestCorridor {

    @MakeVolatile
    @Shadow private boolean hasMadeChest;

}
