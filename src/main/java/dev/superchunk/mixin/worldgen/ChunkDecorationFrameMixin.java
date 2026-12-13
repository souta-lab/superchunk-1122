package dev.superchunk.mixin.worldgen;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.superchunk.worldgen.DecorationBiomes;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import net.minecraft.world.gen.IChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Exception-safe {@link DecorationBiomes} frame bracket (pop254 §6 #4).
 *
 * <p>The frame used to be opened/closed by HEAD/RETURN injects on
 * {@code ChunkGeneratorOverworld.populate}. A RETURN inject never fires
 * when populate throws, so the frame stayed in the calling thread's
 * {@code ThreadLocal} — on a {@code PopulatePool} worker (a fixed,
 * reused thread) it poisoned every later populate on that thread: each
 * subsequent frame nested on top of the stale one and {@code end()}
 * restored the stale frame as "current" forever.
 *
 * <p>The bracket therefore lives here instead: a {@code @WrapOperation}
 * around the single {@code IChunkGenerator.populate(II)V} invoke inside
 * {@code Chunk.populate(IChunkGenerator)} — the one call site every
 * vanilla decoration flow funnels through (server-thread provideChunk /
 * loadChunk and populate workers alike) — with the frame held in a
 * try/finally, so it is closed on the throwing path too. The span
 * covered is exactly the old bracket's span (the generator's populate
 * call, nothing else), and non-Overworld generators keep vanilla
 * behaviour untouched. {@code require = 0} throughout, matching the
 * degrade-to-vanilla contract of
 * {@link ChunkGeneratorOverworldDecorationBiomesMixin}: if the call
 * site moves, the anchor redirect in that mixin simply never sees a
 * frame and resolves through vanilla itself.
 *
 * <p>MCP names in this RFG dev environment, SRG names in the Cleanroom
 * production environment, following the dual-name pattern of
 * {@code ChunkGeneratorOverworldDecorationBiomesMixin}:
 * {@code Chunk.populate(IChunkGenerator)} = {@code func_186034_a},
 * {@code IChunkGenerator.populate} = {@code func_185931_b} (both
 * verified against the MCP stable 39 joined.srg).
 */
@Mixin(Chunk.class)
public abstract class ChunkDecorationFrameMixin {

    @WrapOperation(method = {"populate(Lnet/minecraft/world/gen/IChunkGenerator;)V",
            "func_186034_a(Lnet/minecraft/world/gen/IChunkGenerator;)V"},
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/gen/IChunkGenerator;populate(II)V"),
            remap = false, require = 0)
    private void superchunk$decorateInFrameMcp(IChunkGenerator generator, int x, int z,
                                               Operation<Void> original) {
        superchunk$decorateInFrame(generator, x, z, original);
    }

    @WrapOperation(method = {"populate(Lnet/minecraft/world/gen/IChunkGenerator;)V",
            "func_186034_a(Lnet/minecraft/world/gen/IChunkGenerator;)V"},
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/gen/IChunkGenerator;func_185931_b(II)V"),
            remap = false, require = 0)
    private void superchunk$decorateInFrameSrg(IChunkGenerator generator, int x, int z,
                                               Operation<Void> original) {
        superchunk$decorateInFrame(generator, x, z, original);
    }

    private void superchunk$decorateInFrame(IChunkGenerator generator, int x, int z,
                                            Operation<Void> original) {
        // MixinExtras convention (cf. TerrainPrefetchMixin): the wrapped
        // invoke's receiver travels as the first Operation.call argument.
        // Passing only (x, z) crashes the bridge with
        // IncorrectArgumentCountException — caught by the first real run.
        if (!DecorationBiomes.ENABLED || !(generator instanceof ChunkGeneratorOverworld)) {
            original.call(generator, x, z);
            return;
        }
        DecorationBiomes.begin(x, z);
        try {
            original.call(generator, x, z);
        } finally {
            DecorationBiomes.end();
        }
    }
}
