package dev.superchunk.worldgen.details.biome;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;

/**
 * {@link DecorationBiomes} in the biome filter: for a feature every biome around the decorated
 * chunk lists, the filter gets one of those biomes without the lookup at the block.
 *
 * <p><b>1.12.2 transcription notes.</b> 1.12.2 has no {@code BiomeFilter}/{@code PlacedFeature}/
 * {@code WorldGenLevel}: decoration feature placement lives in {@code BiomeDecorator} and the
 * per-biome {@code WorldGenerator} features, and the biome at a position comes from
 * {@code World.getBiomeProvider().getBiome(pos)} (1122-ADAPT). There is no
 * {@code DecorationBiomes.Region}/{@code superchunk$everywhereBiome} region type to test
 * {@code instanceof} against, and {@code DecorationBiomes}/{@code StageAb} are upstream classes not
 * in this batch (1122-ADAPT dependencies, referenced as upstream). This class is therefore
 * transcribed as an ordinary (unregistered) helper preserving upstream's decision shape — enabled
 * check, region/everywhere-biome shortcut, verify branch, else the original lookup — with:
 * <ul>
 * <li>{@code WorldGenLevel.getBiome(pos) -> Holder<Biome>} read as
 * {@code provider.getBiome(pos) -> Biome};</li>
 * <li>the {@code @WrapOperation} on {@code BiomeFilter.shouldPlace}'s getBiome invoke read as a
 * plain method taking the original lookup as a supplier-shaped seam
 * ({@code originalBiomeAt}), mirroring how the caller would invoke it;</li>
 * <li>the {@code @Local PlacedFeature feature} read as an opaque {@code Object feature} — 1.12.2 has
 * no PlacedFeature type (1122-ADAPT: no import is kept for it; a decoration port supplies the type).</li>
 * </ul>
 * Whether a 1.12.2 "feature listed by every biome around the chunk" shortcut should key on
 * {@code Biome} instances, {@code WorldGenerator} instances, or decorator feature lists is not
 * uniquely determined by upstream — see the batch summary. {@code @Mixin} is kept with the absent
 * 1.21 target name as a marker (1122-ADAPT).
 */
// 1122-ADAPT: targets= string form (upstream @Mixin(BiomeFilter.class)) because the 1.21 class
// does not exist in 1.12.2; a class-literal reference would not compile here.
@Mixin(targets = "net.minecraft.world.level.levelgen.placement.BiomeFilter")
public abstract class MixinBiomeFilterArea {

    // 1122-ADAPT: upstream is
    //   @WrapOperation(method = "shouldPlace", at = @At(value = "INVOKE",
    //       target = "Lnet/minecraft/world/level/WorldGenLevel;getBiome(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/core/Holder;"),
    //       require = 0)
    //   private Holder<Biome> superchunk$areaBiome(WorldGenLevel level, BlockPos pos,
    //           Operation<Holder<Biome>> original, @Local PlacedFeature feature)
    // transcribed below as a plain method (see class notes for the type reads).
    private Biome superchunk$areaBiome(World level, BlockPos pos,
                                       java.util.function.Supplier<Biome> original, Object feature) {
        if (DecorationBiomes.ENABLED && level instanceof DecorationBiomes.Region) {
            DecorationBiomes.Region region = (DecorationBiomes.Region) level;
            // 1122-ADAPT: upstream also gates on
            //   !(dev.superchunk.diag.StageAb.DECORATION_BIOMES && dev.superchunk.diag.StageAb.off())
            // (StageAb is an upstream diag class not ported here); dropped with this note.
            Biome any = region.superchunk$everywhereBiome(feature, pos.getX(), pos.getZ());
            if (any != null) {
                if (DecorationBiomes.VERIFY) {
                    DecorationBiomes.verify(region.superchunk$collectedBiomes(), original.get(),
                            pos.getX(), pos.getY(), pos.getZ());
                }
                return any;
            }
        }
        return original.get();
    }
}
