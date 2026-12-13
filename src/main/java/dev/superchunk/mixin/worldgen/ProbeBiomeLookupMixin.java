// Transcribed from: ~/workspace/superchunk-port/upstream-SuperChunk/src/main/java/dev/superchunk/mixin/MixinProbeBiomeLookup.java
// Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
package dev.superchunk.mixin.worldgen;

import org.spongepowered.asm.mixin.Mixin;

/**
 * No-op probe applied after every other mixin on the classes whose decoration code the
 * q-0243 transcription shortcuts or bypasses (anchor-biome caching in
 * {@code ChunkGeneratorOverworld.populate}, the memoised {@code BiomeDecorator.decorate}
 * setup, the biome provider/world lookup path), so a future foreign-hook scan (upstream:
 * {@code SuperChunkMixinPlugin.postApply} + {@code MixinTargetScan}, neither of which exists
 * in the 1.12.2 tree yet) can detect another mod hooking the same code.
 */
@Mixin(targets = {
        "net.minecraft.world.biome.Biome",
        "net.minecraft.world.biome.BiomeDecorator",
        "net.minecraft.world.biome.BiomeProvider",
        "net.minecraft.world.World",
        "net.minecraft.world.gen.ChunkGeneratorOverworld",
        "net.minecraft.world.gen.feature.WorldGenMinable"
}, priority = Integer.MAX_VALUE)
public abstract class ProbeBiomeLookupMixin {
}
