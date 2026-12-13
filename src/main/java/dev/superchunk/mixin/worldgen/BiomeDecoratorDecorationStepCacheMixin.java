// Transcribed from: ~/workspace/superchunk-port/upstream-SuperChunk/src/main/java/dev/superchunk/mixin/MixinChunkGeneratorDecorationStepCache.java
// Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
package dev.superchunk.mixin.worldgen;

import dev.superchunk.worldgen.DecorationStepCache;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeDecorator;
import net.minecraft.world.gen.ChunkGeneratorSettings;
import net.minecraft.world.gen.feature.WorldGenMinable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Random;

/**
 * Routes {@code BiomeDecorator.decorate} through the memoised setup in
 * {@link DecorationStepCache} (q-0243 Wave D transcription).
 *
 * <p>Upstream (1.21) caches {@code applyBiomeDecoration}'s structure-by-step map, which
 * vanilla rebuilt from the full structure registry for every decorated chunk. The 1.12.2
 * per-chunk rebuild of the same shape sits at the head of {@code BiomeDecorator.decorate}:
 * it re-parses the generator-options JSON into a fresh {@code ChunkGeneratorSettings} and
 * allocates eleven fresh {@code WorldGenMinable} ore generators on every call. Both are pure
 * functions of keys that do not change during generation (the options string; the settings
 * identity), so they are memoised in {@link DecorationStepCache} and this injection assigns
 * the cached objects to the same fields vanilla assigns, then runs the same
 * {@code genDecorations} call. The body below mirrors vanilla 1.12.2
 * {@code BiomeDecorator.decorate} statement for statement (including the {@code decorating}
 * guard and the trailing {@code decorating = false}); subclasses that override
 * {@code decorate} never reach this code, and subclasses that override only
 * {@code genDecorations} still dispatch virtually to their own implementation.
 *
 * <p>With {@code -Dsuperchunk.worldgen.decorationStepCache=false} the injection returns
 * without cancelling and vanilla's own setup runs unchanged.
 */
@Mixin(BiomeDecorator.class)
public abstract class BiomeDecoratorDecorationStepCacheMixin {

    @Shadow
    protected boolean decorating;

    @Shadow
    protected BlockPos chunkPos;

    @Shadow
    protected ChunkGeneratorSettings chunkProviderSettings;

    @Shadow
    protected WorldGenMinable dirtGen;

    @Shadow
    protected WorldGenMinable gravelOreGen;

    @Shadow
    protected WorldGenMinable graniteGen;

    @Shadow
    protected WorldGenMinable dioriteGen;

    @Shadow
    protected WorldGenMinable andesiteGen;

    @Shadow
    protected WorldGenMinable coalGen;

    @Shadow
    protected WorldGenMinable ironGen;

    @Shadow
    protected WorldGenMinable goldGen;

    @Shadow
    protected WorldGenMinable redstoneGen;

    @Shadow
    protected WorldGenMinable diamondGen;

    @Shadow
    protected WorldGenMinable lapisGen;

    @Shadow
    protected abstract void genDecorations(Biome biomeIn, World worldIn, Random random);

    @Inject(method = "decorate(Lnet/minecraft/world/World;Ljava/util/Random;Lnet/minecraft/world/biome/Biome;Lnet/minecraft/util/math/BlockPos;)V",
            at = @At("HEAD"), cancellable = true, require = 0, allow = 1)
    private void superchunk$decorateCached(World worldIn, Random random, Biome biome, BlockPos pos,
                                            CallbackInfo ci) {
        if (!DecorationStepCache.ENABLED) {
            return;
        }
        if (this.decorating) {
            throw new RuntimeException("Already decorating");
        }
        ChunkGeneratorSettings settings = DecorationStepCache.settingsFor(worldIn);
        DecorationStepCache.OreGens gens = DecorationStepCache.oreGensFor(settings);
        this.chunkProviderSettings = settings;
        this.chunkPos = pos;
        this.dirtGen = gens.dirtGen;
        this.gravelOreGen = gens.gravelOreGen;
        this.graniteGen = gens.graniteGen;
        this.dioriteGen = gens.dioriteGen;
        this.andesiteGen = gens.andesiteGen;
        this.coalGen = gens.coalGen;
        this.ironGen = gens.ironGen;
        this.goldGen = gens.goldGen;
        this.redstoneGen = gens.redstoneGen;
        this.diamondGen = gens.diamondGen;
        this.lapisGen = gens.lapisGen;
        this.genDecorations(biome, worldIn, random);
        this.decorating = false;
        ci.cancel();
    }
}
