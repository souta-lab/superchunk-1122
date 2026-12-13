// Transcribed from: ~/workspace/superchunk-port/upstream-SuperChunk/src/main/java/dev/superchunk/mixin/MixinChunkGeneratorDecorationBiomes.java
// Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
package dev.superchunk.mixin.worldgen;

import dev.superchunk.worldgen.DecorationBiomes;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Brackets {@code ChunkGeneratorOverworld.populate(x, z)} with a
 * {@link DecorationBiomes} frame and serves the populate anchor-biome lookup
 * ({@code world.getBiome(origin + (16, 0, 16))}) from that frame once it has been resolved
 * through vanilla itself (q-0243 Wave D transcription).
 *
 * <p>Upstream (1.21) hooks {@code ChunkGenerator#applyBiomeDecoration}: vanilla's collected
 * 3x3 biome set is noted at the {@code retainAll}, and when every collected biome lists a
 * feature, the per-position {@code BiomeFilter} lookup is handed a collected biome instead.
 * 1.12.2's decoration unit is one {@code populate} call whose anchor biome is resolved once
 * at its head; the frame opened at {@code populate} HEAD plays the role of upstream's
 * collected set for the chunk, and the anchor redirect below is the corresponding single
 * lookup site. {@code require = 0} throughout: wherever the pattern moves, vanilla runs
 * unchanged and the frame simply never resolves an anchor.
 *
 * <p>MCP names in this RFG dev environment, SRG names in the Cleanroom production
 * environment, following the dual-name pattern of {@code ChunkGeneratorOverworldMixin}:
 * {@code populate} = {@code func_185931_b}, {@code World.getBiome} = {@code func_180494_b}.
 */
@Mixin(ChunkGeneratorOverworld.class)
public abstract class ChunkGeneratorOverworldDecorationBiomesMixin {

    @Inject(method = {"populate(II)V", "func_185931_b(II)V"},
            at = @At("HEAD"), remap = false, require = 0, allow = 1)
    private void superchunk$beginDecorationBiomes(int x, int z, CallbackInfo ci) {
        if (DecorationBiomes.ENABLED) {
            DecorationBiomes.begin(x, z);
        }
    }

    @Inject(method = {"populate(II)V", "func_185931_b(II)V"},
            at = @At("RETURN"), remap = false, require = 0, allow = 1)
    private void superchunk$endDecorationBiomes(int x, int z, CallbackInfo ci) {
        if (DecorationBiomes.ENABLED) {
            DecorationBiomes.end();
        }
    }

    @Redirect(method = {"populate(II)V", "func_185931_b(II)V"},
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/World;getBiome(Lnet/minecraft/util/math/BlockPos;)Lnet/minecraft/world/biome/Biome;"),
            remap = false, require = 0, allow = 1)
    private Biome superchunk$anchorBiomeMcp(World world, BlockPos pos) {
        Biome cached = DecorationBiomes.ENABLED ? DecorationBiomes.anchorBiome(world, pos) : null;
        return cached != null ? cached : world.getBiome(pos);
    }

    @Redirect(method = {"populate(II)V", "func_185931_b(II)V"},
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/World;func_180494_b(Lnet/minecraft/util/math/BlockPos;)Lnet/minecraft/world/biome/Biome;"),
            remap = false, require = 0, allow = 1)
    private Biome superchunk$anchorBiomeSrg(World world, BlockPos pos) {
        Biome cached = DecorationBiomes.ENABLED ? DecorationBiomes.anchorBiome(world, pos) : null;
        return cached != null ? cached : world.getBiome(pos);
    }
}
