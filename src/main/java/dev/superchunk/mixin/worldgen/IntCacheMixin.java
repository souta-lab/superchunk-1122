package dev.superchunk.mixin.worldgen;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.worldgen.ThreadLocalIntCache;
import net.minecraft.world.gen.layer.IntCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Routes vanilla {@link IntCache} through {@link ThreadLocalIntCache}.
 *
 * <p>Vanilla {@code IntCache} serialises every {@code GenLayer} caller on one static monitor.
 * With the thread-local pools, biome generation for different chunks can run fully in
 * parallel, which is the safety foundation for the Phase 1 prefetch pool (Phase 1B).
 * When the {@code threadLocalIntCache} config toggle is off, the injections fall through
 * to the vanilla synchronized implementation unchanged.
 */
@Mixin(IntCache.class)
public abstract class IntCacheMixin {

    @Inject(method = "getIntCache", at = @At("HEAD"), cancellable = true)
    private static void superchunk$getIntCache(int size, CallbackInfoReturnable<int[]> cir) {
        if (SuperChunkMod.config().threadLocalIntCache()) {
            cir.setReturnValue(ThreadLocalIntCache.getIntCache(size));
        }
    }

    @Inject(method = "resetIntCache", at = @At("HEAD"), cancellable = true)
    private static void superchunk$resetIntCache(CallbackInfo ci) {
        if (SuperChunkMod.config().threadLocalIntCache()) {
            ThreadLocalIntCache.resetIntCache();
            ci.cancel();
        }
    }

    @Inject(method = "getCacheSizes", at = @At("HEAD"), cancellable = true)
    private static void superchunk$getCacheSizes(CallbackInfoReturnable<String> cir) {
        if (SuperChunkMod.config().threadLocalIntCache()) {
            cir.setReturnValue(ThreadLocalIntCache.getCacheSizes());
        }
    }
}
