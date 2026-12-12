package dev.superchunk.mixin.worldgen;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.worldgen.FastNoiseCache;
import dev.superchunk.worldgen.FastNoiseOctaves;
import net.minecraft.world.gen.NoiseGeneratorOctaves;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Wires the CPU noise optimisation into production (q-superchunk-port-0217).
 *
 * <p>PLAN §4.1 item 2c: {@link FastNoiseOctaves} (hoisted, bit-exact replica of
 * vanilla {@code NoiseGeneratorImproved}/{@code NoiseGeneratorOctaves}) existed
 * since Phase 1A but had no production call site — the only terrain routes
 * were the GPU bridges, so with the GPU off the {@code worldgen.fastNoise}
 * toggle governed nothing and vanilla noise ran unoptimised. This mixin
 * intercepts the 10-argument {@code generateNoiseOctaves} on the vanilla class
 * itself, which every vanilla generator (Overworld / Hell / End) calls, and
 * serves it from the fast replica when the toggle is on and the source is an
 * exact-class instance whose tables capture exactly. Any other shape falls
 * through to vanilla untouched. The 7-argument bouncer overload delegates to
 * this method in vanilla, so it is covered without a second injection.
 *
 * <p>Bit-exactness: {@code FastNoiseOctavesTest} proves the replica against
 * live vanilla instances (raw-bit equality, including the 2D specialisation).
 * Thread-safety: captures are immutable/stateless and cached per source
 * instance in {@link FastNoiseCache}.
 *
 * <p>MCP name in the RFG dev environment, SRG name ({@code func_76304_a}) in
 * the Cleanroom production environment, following the dual-name pattern of
 * {@code ChunkGeneratorOverworldMixin}.
 */
@Mixin(NoiseGeneratorOctaves.class)
public abstract class NoiseGeneratorOctavesMixin {

    @Inject(method = {"generateNoiseOctaves([DIIIIIIDDD)[D", "func_76304_a([DIIIIIIDDD)[D"},
            at = @At("HEAD"), remap = false, cancellable = true, require = 1, allow = 1)
    private void superchunk$generateNoiseOctavesFast(double[] out, int xOffset, int yOffset, int zOffset,
                                                     int xSize, int ySize, int zSize,
                                                     double xScale, double yScale, double zScale,
                                                     CallbackInfoReturnable<double[]> cir) {
        if (!SuperChunkMod.config().fastNoise()) {
            return;
        }
        FastNoiseOctaves fast = FastNoiseCache.get((NoiseGeneratorOctaves) (Object) this);
        if (fast == null) {
            return;
        }
        cir.setReturnValue(fast.generateNoiseOctaves(out, xOffset, yOffset, zOffset,
                xSize, ySize, zSize, xScale, yScale, zScale));
    }
}
