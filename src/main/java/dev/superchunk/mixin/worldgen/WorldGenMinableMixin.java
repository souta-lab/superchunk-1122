package dev.superchunk.mixin.worldgen;

import dev.superchunk.worldgen.MinableRuns;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.gen.feature.WorldGenMinable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Random;

/**
 * Routes {@code WorldGenMinable.generate} through the chunk-direct
 * {@link MinableRuns} replica. On any stand-down signal (see
 * {@link MinableRuns#applicable}) the injection does not cancel and vanilla
 * generation proceeds unchanged. Subclasses that override {@code generate}
 * never reach this code; subclasses that inherit it share the same private
 * fields the replica reads, so they get identical behaviour.
 *
 * <p>MCP name in the RFG dev environment, SRG name ({@code func_180709_b}) in
 * the Cleanroom production environment, following the dual-name pattern of
 * {@code ChunkGeneratorOverworldMixin}.
 */
@Mixin(WorldGenMinable.class)
public abstract class WorldGenMinableMixin {

    @Inject(method = {"generate(Lnet/minecraft/world/World;Ljava/util/Random;Lnet/minecraft/util/math/BlockPos;)Z",
            "func_180709_b(Lnet/minecraft/world/World;Ljava/util/Random;Lnet/minecraft/util/math/BlockPos;)Z"},
            at = @At("HEAD"), remap = false, cancellable = true, require = 1, allow = 1)
    private void superchunk$generateMinableDirect(World worldIn, Random rand, BlockPos position,
                                                  CallbackInfoReturnable<Boolean> cir) {
        WorldGenMinable self = (WorldGenMinable) (Object) this;
        if (!MinableRuns.applicable(self, worldIn)) {
            return;
        }
        MinableRuns.Config config = MinableRuns.configOf(self);
        if (config == null || config.oreBlock() == null || config.predicate() == null) {
            return;
        }
        cir.setReturnValue(MinableRuns.generate(worldIn, rand, position, config));
    }
}
