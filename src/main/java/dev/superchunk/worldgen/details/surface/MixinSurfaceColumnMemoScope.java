package dev.superchunk.worldgen.details.surface;

import dev.superchunk.worldgen.detailsimpl.surface.SurfaceMemoScope;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Arms the surface column memo ({@link MixinSurfaceColumnMemo}) for the duration of
 * {@code ChunkGeneratorOverworld.replaceBiomeBlocks} — the one 1.12.2 call whose
 * per-column reads/writes all route through {@code ChunkPrimer.getBlockState} /
 * {@code setBlockState} (via {@code Biome.genTerrainBlocks}). HEAD arms, RETURN disarms
 * (RETURN fires on the Forge-event early return too, so the pair stays balanced).
 */
@Mixin(ChunkGeneratorOverworld.class)
public abstract class MixinSurfaceColumnMemoScope {

    @Inject(method = "replaceBiomeBlocks", at = @At("HEAD"), require = 0)
    private void superchunk$armSurfaceMemo(int x, int z, ChunkPrimer primer, Biome[] biomesIn, CallbackInfo ci) {
        SurfaceMemoScope.arm(primer);
    }

    @Inject(method = "replaceBiomeBlocks", at = @At("RETURN"), require = 0)
    private void superchunk$disarmSurfaceMemo(int x, int z, ChunkPrimer primer, Biome[] biomesIn, CallbackInfo ci) {
        SurfaceMemoScope.disarm(primer);
    }
}
