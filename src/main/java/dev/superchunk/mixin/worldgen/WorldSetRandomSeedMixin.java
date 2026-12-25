package dev.superchunk.mixin.worldgen;

import dev.superchunk.worldgen.ThreadLocalWorldRandom;
import net.minecraft.world.World;
import net.minecraft.world.storage.WorldInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Random;

/**
 * Isolates {@link World#setRandomSeed(int, int, int)} onto a per-thread {@link Random}
 * via {@link ThreadLocalWorldRandom} so parallel structure generation and server-thread
 * {@code World.rand} accesses never race (q-superchunk-port-0599 seat 1 / q-superchunk-port-0601).
 */
@Mixin(World.class)
public abstract class WorldSetRandomSeedMixin {

    @Shadow
    public abstract WorldInfo getWorldInfo();

    @Inject(method = "setRandomSeed(III)Ljava/util/Random;", at = @At("HEAD"), cancellable = true)
    private void superchunk$isolateSetRandomSeed(int p_72843_1_, int p_72843_2_, int p_72843_3_,
                                                 CallbackInfoReturnable<Random> cir) {
        cir.setReturnValue(ThreadLocalWorldRandom.setRandomSeed(
                p_72843_1_, p_72843_2_, this.getWorldInfo().getSeed(), p_72843_3_));
    }
}
