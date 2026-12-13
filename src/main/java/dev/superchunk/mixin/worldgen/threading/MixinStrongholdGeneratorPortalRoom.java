/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/mixin/threading/MixinStrongholdGeneratorPortalRoom.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.mixin.worldgen.threading;

import dev.superchunk.worldgen.threading.asm.MakeVolatile;
import net.minecraft.world.gen.structure.StructureStrongholdPieces;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

// 1.21 hasPlacedSpawner -> 1.12.2 PortalRoom.hasSpawner.
@Mixin(StructureStrongholdPieces.PortalRoom.class)
public class MixinStrongholdGeneratorPortalRoom {

    @MakeVolatile
    @Shadow private boolean hasSpawner;

}
