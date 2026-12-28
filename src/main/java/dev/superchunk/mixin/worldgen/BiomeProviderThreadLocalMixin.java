package dev.superchunk.mixin.worldgen;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeProvider;
import net.minecraft.world.storage.WorldInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.Random;

/**
 * Gives off-thread worldgen workers their own {@link BiomeProvider} instance
 * (private {@code GenLayer} stack and {@code BiomeCache}) so multi-threaded
 * chunk generation runs completely lock-free without racing on
 * {@code GenLayer.chunkSeed}.
 */
@Mixin(BiomeProvider.class)
public abstract class BiomeProviderThreadLocalMixin {

    @Unique
    private static final ThreadLocal<Boolean> SUPERCHUNK_CREATING = new ThreadLocal<>();

    @Unique
    private WorldInfo superchunk$worldInfo;

    @Unique
    private Thread superchunk$ownerThread;

    @Unique
    private ThreadLocal<BiomeProvider> superchunk$workerProvider;

    @Inject(method = "<init>(Lnet/minecraft/world/storage/WorldInfo;)V", at = @At("RETURN"))
    private void superchunk$captureWorldInfo(WorldInfo info, CallbackInfo ci) {
        if (Boolean.TRUE.equals(SUPERCHUNK_CREATING.get())) {
            return;
        }
        if (((Object) this).getClass() == BiomeProvider.class && info != null) {
            this.superchunk$worldInfo = info;
            this.superchunk$ownerThread = Thread.currentThread();
            this.superchunk$workerProvider = new ThreadLocal<>();
        }
    }

    @Unique
    private BiomeProvider superchunk$localIfOffThread() {
        if (this.superchunk$workerProvider == null || Thread.currentThread() == this.superchunk$ownerThread) {
            return null;
        }
        BiomeProvider local = this.superchunk$workerProvider.get();
        if (local == null) {
            SUPERCHUNK_CREATING.set(Boolean.TRUE);
            try {
                local = new BiomeProvider(this.superchunk$worldInfo);
            } finally {
                SUPERCHUNK_CREATING.remove();
            }
            this.superchunk$workerProvider.set(local);
        }
        return local;
    }

    @Inject(method = "getBiomesForGeneration([Lnet/minecraft/world/biome/Biome;IIII)[Lnet/minecraft/world/biome/Biome;",
            at = @At("HEAD"), cancellable = true)
    private void superchunk$localBiomesForGen(Biome[] biomes, int x, int z, int width, int height,
                                              CallbackInfoReturnable<Biome[]> cir) {
        BiomeProvider local = superchunk$localIfOffThread();
        if (local != null) {
            cir.setReturnValue(local.getBiomesForGeneration(biomes, x, z, width, height));
        }
    }

    @Inject(method = "getBiomes([Lnet/minecraft/world/biome/Biome;IIIIZ)[Lnet/minecraft/world/biome/Biome;",
            at = @At("HEAD"), cancellable = true)
    private void superchunk$localBiomes(Biome[] listToReuse, int x, int z, int width, int length,
                                        boolean cacheFlag, CallbackInfoReturnable<Biome[]> cir) {
        BiomeProvider local = superchunk$localIfOffThread();
        if (local != null) {
            cir.setReturnValue(local.getBiomes(listToReuse, x, z, width, length, cacheFlag));
        }
    }

    @Inject(method = "getBiome(Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/world/biome/Biome;)Lnet/minecraft/world/biome/Biome;",
            at = @At("HEAD"), cancellable = true)
    private void superchunk$localGetBiome(BlockPos pos, Biome defaultBiome, CallbackInfoReturnable<Biome> cir) {
        BiomeProvider local = superchunk$localIfOffThread();
        if (local != null) {
            cir.setReturnValue(local.getBiome(pos, defaultBiome));
        }
    }

    @Inject(method = "areBiomesViable(IIILjava/util/List;)Z",
            at = @At("HEAD"), cancellable = true)
    private void superchunk$localAreBiomesViable(int x, int z, int radius, List<Biome> allowed,
                                                 CallbackInfoReturnable<Boolean> cir) {
        BiomeProvider local = superchunk$localIfOffThread();
        if (local != null) {
            cir.setReturnValue(local.areBiomesViable(x, z, radius, allowed));
        }
    }

    @Inject(method = "findBiomePosition(IIILjava/util/List;Ljava/util/Random;)Lnet/minecraft/util/math/BlockPos;",
            at = @At("HEAD"), cancellable = true)
    private void superchunk$localFindBiomePosition(int x, int z, int range, List<Biome> biomes, Random random,
                                                   CallbackInfoReturnable<BlockPos> cir) {
        BiomeProvider local = superchunk$localIfOffThread();
        if (local != null) {
            cir.setReturnValue(local.findBiomePosition(x, z, range, biomes, random));
        }
    }
}
