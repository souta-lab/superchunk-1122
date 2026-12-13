/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/mixin/threading/MixinSwampHutGenerator.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.mixin.worldgen.threading;

import dev.superchunk.worldgen.threading.asm.MakeVolatile;
import net.minecraft.world.gen.structure.ComponentScatteredFeaturePieces;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

// 1.21 spawnedWitch/spawnedCat -> 1.12.2 SwampHut has only hasWitch (the witch-cat
// pair arrived in a later version; 1.12.2 spawns no cat in the hut).
@Mixin(ComponentScatteredFeaturePieces.SwampHut.class)
public class MixinSwampHutGenerator {

    @MakeVolatile
    @Shadow private boolean hasWitch;

}
