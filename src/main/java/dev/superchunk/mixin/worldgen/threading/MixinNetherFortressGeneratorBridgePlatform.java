/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/mixin/threading/MixinNetherFortressGeneratorBridgePlatform.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.mixin.worldgen.threading;

import dev.superchunk.worldgen.threading.asm.MakeVolatile;
import net.minecraft.world.gen.structure.StructureNetherBridgePieces;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

// 1.21 MonsterThrone.hasPlacedSpawner -> 1.12.2 Throne.hasSpawner.
@Mixin(StructureNetherBridgePieces.Throne.class)
public class MixinNetherFortressGeneratorBridgePlatform {

    @MakeVolatile
    @Shadow private boolean hasSpawner;

}
