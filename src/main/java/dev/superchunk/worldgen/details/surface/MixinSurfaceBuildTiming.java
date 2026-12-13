package dev.superchunk.worldgen.details.surface;

import dev.superchunk.worldgen.detailsimpl.surface.SurfaceTiming;

import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// 1122-ADAPT: transcribed from upstream dev.superchunk.mixin.MixinSurfaceBuildTiming. Upstream wraps
// SurfaceSystem.buildSurface(RandomState, BiomeManager, Registry<Biome>, boolean, WorldGenerationContext,
// ChunkAccess, NoiseChunk, SurfaceRules.RuleSource) at priority 1500 so it is the outer wrapper.
// 1.12.2 has no SurfaceSystem: the surface pass is ChunkGeneratorOverworld.replaceBiomeBlocks(int, int,
// ChunkPrimer, Biome[]) (func_180771_a) -- the per-column Biome.generateBiomeTerrain loop driven from the
// generator -- so the target is read onto that method. The chunk coordinates for
// SurfaceTiming.half come from the (x, z) arguments instead of chunk.getPos(). The higher priority is
// kept so this timing stays outside the other surface hooks.

/**
 * {@link SurfaceTiming}: times each chunk's surface pass when
 * {@code -Dsuperchunk.debug.surfaceTiming=true}, reported at server stop.
 *
 * <p><b>Firing-audit conversion (2026-12-13).</b> The previous form used MixinExtras
 * {@code @WrapMethod} over both the MCP and SRG spellings of the target. The mixin
 * APPLIED (cleanmix.log) yet the handler never ran across full world generation with
 * the gate enabled (audit probe runs: zero hits while the neighbouring NEW-site wraps
 * fired normally) — the same silent death as the q-0271 recount hook. Converted to a
 * core {@code @Inject} HEAD/RETURN pair driving {@link SurfaceTiming#begin(int)} /
 * {@link SurfaceTiming#end()}, with a first-fire log line. The audit also found
 * {@link SurfaceTiming#report()} had no caller anywhere in the tree; a shutdown hook
 * registered below now emits the report at server stop when the gate is on.
 */
@Mixin(value = ChunkGeneratorOverworld.class, priority = 1500)
public abstract class MixinSurfaceBuildTiming {

    @Unique
    private static final java.util.concurrent.atomic.AtomicBoolean SUPERCHUNK$LOGGED =
            new java.util.concurrent.atomic.AtomicBoolean();

    static {
        if (SurfaceTiming.ENABLED) {
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    SurfaceTiming.report();
                } catch (Throwable ignored) {
                    // shutdown-time diagnostics only; never fail the stop
                }
            }, "SuperChunk-SurfaceTiming-Report"));
        }
    }

    @Inject(method = "replaceBiomeBlocks", at = @At("HEAD"), require = 0)
    private void superchunk$timeStart(int x, int z, ChunkPrimer primer, Biome[] biomes, CallbackInfo ci) {
        if (!SurfaceTiming.ENABLED) {
            return;
        }
        if (SUPERCHUNK$LOGGED.compareAndSet(false, true)) {
            org.apache.logging.log4j.LogManager.getLogger("SuperChunk-Worldgen").info(
                    "[surfacetiming] surface-pass timing active");
        }
        SurfaceTiming.begin(SurfaceTiming.half(x, z));
    }

    @Inject(method = "replaceBiomeBlocks", at = @At("RETURN"), require = 0)
    private void superchunk$timeEnd(int x, int z, ChunkPrimer primer, Biome[] biomes, CallbackInfo ci) {
        if (!SurfaceTiming.ENABLED) {
            return;
        }
        SurfaceTiming.end();
    }
}
