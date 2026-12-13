/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/mixin/threading/MixinWoodlandMansionGeneratorMansionParameters.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.mixin.worldgen.threading;

import dev.superchunk.worldgen.threading.ConcurrentFlagMatrix;
import net.minecraft.world.gen.structure.WoodlandMansionPieces;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

// 1.21 MansionGrid.<init> news SimpleGrid -> 1.12.2 Grid.<init> news SimpleGrid.
// NOTE: Grid/SimpleGrid are package-private in 1.12.2 MCP sources; a string target
// for the mixin and the REDIRECT return type may need an access transformer at
// integration time (see ConcurrentFlagMatrix's class comment).
@SuppressWarnings({"InvalidInjectorMethodSignature", "MixinAnnotationTarget"})
@Mixin(targets = "net.minecraft.world.gen.structure.WoodlandMansionPieces$Grid")
public class MixinWoodlandMansionGeneratorMansionParameters {

    @SuppressWarnings("UnresolvedMixinReference")
    @Redirect(method = "<init>", at = @At(value = "NEW", target = "net/minecraft/world/gen/structure/WoodlandMansionPieces$SimpleGrid"))
    private WoodlandMansionPieces.SimpleGrid superchunk$redirectNewMatrix(int n, int m, int fallback) {
        return new ConcurrentFlagMatrix(n, m, fallback);
    }

}
