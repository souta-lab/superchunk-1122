package dev.superchunk.mixin.lighting;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.config.SuperChunkConfig;
import dev.superchunk.lighting.LightEngine;
import dev.superchunk.lighting.VanillaLightVolume;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Routes {@code World.checkLightFor} through SuperChunk's native lighting
 * engine (q-superchunk-port-0219).
 *
 * <p>The engine reproduces vanilla's propagation rules and update-range
 * caps exactly (see {@link LightEngine}); this mixin only swaps the
 * implementation when the {@code lighting.*} config toggles allow it for
 * the light type. The whole {@code mixin.lighting} group is stood down by
 * {@code SuperChunkMixinPlugin} when an external lighting engine
 * (Pulsar / Alfheim / Phosphor / Hesperus) is present — the hybrid rule —
 * so this injection never coexists with a replacement engine.
 */
@Mixin(World.class)
public abstract class WorldLightMixin {

    @Inject(method = "checkLightFor", at = @At("HEAD"), cancellable = true)
    private void superchunk$checkLightFor(EnumSkyBlock lightType, BlockPos pos,
                                          CallbackInfoReturnable<Boolean> cir) {
        SuperChunkConfig config = SuperChunkMod.config();
        if (!config.lightingEnabled()) {
            return;
        }
        if (lightType == EnumSkyBlock.SKY ? !config.lightingSkyLight() : !config.lightingBlockLight()) {
            return;
        }
        World world = (World) (Object) this;
        boolean sky = lightType == EnumSkyBlock.SKY;
        cir.setReturnValue(LightEngine.checkLight(
                new VanillaLightVolume(world, lightType, config.lithiumBlockStateFlags()),
                sky, pos.getX(), pos.getY(), pos.getZ()));
    }
}
