// Transcribed from: ~/workspace/superchunk-port/upstream-SuperChunk/src/main/java/dev/superchunk/mixin/MixinChunkGeneratorDecorationStepCache.java
package dev.superchunk.mixin.worldgen;

import dev.superchunk.worldgen.DecorationStepCache;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeDecorator;
import net.minecraft.world.biome.BiomePlains;
import net.minecraft.world.gen.ChunkGeneratorSettings;
import net.minecraft.world.gen.NoiseGeneratorPerlin;
import net.minecraft.world.gen.feature.WorldGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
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
    protected WorldGenerator dirtGen;

    @Shadow
    protected WorldGenerator gravelOreGen;

    @Shadow
    protected WorldGenerator graniteGen;

    @Shadow
    protected WorldGenerator dioriteGen;

    @Shadow
    protected WorldGenerator andesiteGen;

    @Shadow
    protected WorldGenerator coalGen;

    @Shadow
    protected WorldGenerator ironGen;

    @Shadow
    protected WorldGenerator goldGen;

    @Shadow
    protected WorldGenerator redstoneGen;

    @Shadow
    protected WorldGenerator diamondGen;

    @Shadow
    protected WorldGenerator lapisGen;

    @Shadow
    protected abstract void genDecorations(Biome biomeIn, World worldIn, Random random);

    @Unique
    private static final ThreadLocal<Boolean> SUPERCHUNK_IN_WORKER_CLONE = new ThreadLocal<>();

    @Unique
    private final ThreadLocal<BiomeDecorator> superchunk$workerDecorator = new ThreadLocal<>();

    @Unique
    private BiomeDecorator superchunk$cloneForWorker() {
        BiomeDecorator copy = new BiomeDecorator();
        superchunk$syncConfigFrom((BiomeDecorator) (Object) this, copy);
        return copy;
    }

    @Unique
    private static void superchunk$syncConfigFrom(BiomeDecorator self, BiomeDecorator copy) {
        copy.waterlilyPerChunk = self.waterlilyPerChunk;
        copy.treesPerChunk = self.treesPerChunk;
        copy.extraTreeChance = self.extraTreeChance;
        copy.flowersPerChunk = self.flowersPerChunk;
        copy.grassPerChunk = self.grassPerChunk;
        copy.deadBushPerChunk = self.deadBushPerChunk;
        copy.mushroomsPerChunk = self.mushroomsPerChunk;
        copy.reedsPerChunk = self.reedsPerChunk;
        copy.cactiPerChunk = self.cactiPerChunk;
        copy.gravelPatchesPerChunk = self.gravelPatchesPerChunk;
        copy.sandPatchesPerChunk = self.sandPatchesPerChunk;
        copy.clayPerChunk = self.clayPerChunk;
        copy.bigMushroomsPerChunk = self.bigMushroomsPerChunk;
        copy.generateFalls = self.generateFalls;
    }

    @Unique
    private static void superchunk$applyDeterministicPlainsCounts(BiomeDecorator local, Biome biome, BlockPos pos) {
        // BiomePlains.decorate mutates singleton Biomes.PLAINS.decorator.flowersPerChunk
        // and grassPerChunk per chunk before calling super.decorate; recompute them
        // deterministically on the worker-local decorator so concurrent Plains workers
        // never race on the singleton decorator's counts (q-superchunk-port-0711).
        if (biome != null && biome.getClass() == BiomePlains.class && pos != null) {
            NoiseGeneratorPerlin grassNoise = BiomeNoiseAccessor.superchunk$getGrassColorNoise();
            if (grassNoise != null) {
                double d0 = grassNoise.getValue((double) (pos.getX() + 8) / 200.0D,
                        (double) (pos.getZ() + 8) / 200.0D);
                if (d0 < -0.8D) {
                    local.flowersPerChunk = 15;
                    local.grassPerChunk = 5;
                } else {
                    local.flowersPerChunk = 4;
                    local.grassPerChunk = 10;
                }
            }
        }
    }

    @Inject(method = "decorate(Lnet/minecraft/world/World;Ljava/util/Random;Lnet/minecraft/world/biome/Biome;Lnet/minecraft/util/math/BlockPos;)V",
            at = @At("HEAD"), cancellable = true, require = 0, allow = 1)
    private void superchunk$decorateCached(World worldIn, Random random, Biome biome, BlockPos pos,
                                            CallbackInfo ci) {
        if (!DecorationStepCache.ENABLED) {
            return;
        }
        if (!Boolean.TRUE.equals(SUPERCHUNK_IN_WORKER_CLONE.get())
                && Thread.currentThread().getName().startsWith("SuperChunk-")
                && ((Object) this).getClass() == BiomeDecorator.class) {
            BiomeDecorator local = this.superchunk$workerDecorator.get();
            if (local == null) {
                local = superchunk$cloneForWorker();
                this.superchunk$workerDecorator.set(local);
            } else {
                superchunk$syncConfigFrom((BiomeDecorator) (Object) this, local);
            }
            superchunk$applyDeterministicPlainsCounts(local, biome, pos);
            SUPERCHUNK_IN_WORKER_CLONE.set(Boolean.TRUE);
            try {
                local.decorate(worldIn, random, biome, pos);
            } finally {
                SUPERCHUNK_IN_WORKER_CLONE.remove();
            }
            ci.cancel();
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
