package dev.superchunk.worldgen.details.biome;

import org.spongepowered.asm.mixin.Mixin;

/**
 * No-op probe applied after every other mixin on the classes whose code SuperChunk's shortcuts
 * replace or bypass (biome and climate lookups, ore RNG, whole-method replicas, the GPU block
 * writer); {@code SuperChunkMixinPlugin.postApply} scans the finished classes for other mods'
 * mixins ({@link dev.superchunk.MixinTargetScan}).
 *
 * <p><b>1.12.2 transcription notes.</b> The probe's payload is its target list, so the transcription
 * is the list, read into 1.12.2 class names (1122-ADAPT, item by item):
 * <ul>
 * <li>kept (same role, 1.12.2 name): {@code BiomeManager} -> {@code net.minecraft.world.biome.BiomeProvider}
 * (plus {@code BiomeCache}, the 1.12.2 memo layer upstream's manager sat in front of);
 * {@code FlatLevelSource} -> {@code net.minecraft.world.gen.ChunkProviderFlat} (+ {@code FlatGeneratorInfo});
 * {@code Heightmap} has no class in 1.12.2 (the heightmap is an {@code int[]} on {@code Chunk}) ->
 * {@code net.minecraft.world.chunk.Chunk}; {@code PalettedContainer}/{@code HashMapPalette} ->
 * {@code net.minecraft.world.chunk.BlockStateContainer} (+ its {@code BitArray});
 * {@code ProtoChunk}/{@code LevelChunkSection}/{@code LevelChunk}/{@code ImposterProtoChunk} ->
 * {@code ChunkPrimer}/{@code Chunk} (+ {@code ExtendedBlockStorage}).</li>
 * <li>dropped (no 1.12.2 counterpart at all): the whole {@code Climate$*} family
 * ({@code ParameterList}, {@code RTree}, {@code Node}, {@code SubTree}, {@code Leaf},
 * {@code TargetPoint}, {@code Parameter}, {@code Sampler}), {@code MultiNoiseBiomeSource},
 * {@code BiomeFilter}/{@code PlacedFeature} and the placement-filter set, {@code SurfaceSystem}/
 * {@code SurfaceRules$*} (the entire surface-rule tree), {@code Xoroshiro*} RNG classes,
 * {@code DensityFunctions$EndIslandDensityFunction}, {@code NoiseBasedChunkGenerator} ->
 * {@code ChunkGeneratorOverworld}, {@code OreVeinifier}/{@code Beardifier}/{@code Aquifer$*}/
 * {@code MaterialRuleList} (no 1.12.2 counterparts in the vanilla generator), {@code OreFeature}
 * (1.12.2 ore is {@code WorldGenMinable} features run by decorators), {@code JigsawPlacement$Placer},
 * {@code ClassInstanceMultiMap} (no such util class in 1.12.2), {@code SimplexNoise} ->
 * {@code net.minecraft.world.gen.NoiseGeneratorSimplex} kept under its 1.12.2 name.</li>
 * <li>kept under 1.12.2 names where the class exists with the same fqcn shape:
 * {@code net.minecraft.world.level.chunk.storage.RegionFileStorage/RegionFile} ->
 * {@code net.minecraft.world.chunk.storage.RegionFileCache}/{@code RegionFile}
 * (1.12.2 region-file classes; the storage class upstream probed for ExistingRegionFiles' reads
 * has its 1.12.2 reads in {@code ChunkProviderServer}/{@code AnvilChunkLoader}, listed below);
 * {@code TagMatchTest/BlockMatchTest/...} structure-template tests ->
 * {@code net.minecraft.world.gen.structure.template.TemplateBlockAccess} neighbourhood
 * ({@code Template} processor classes do not map 1:1; listed conservatively).</li>
 * </ul>
 * This mapping is a judgement call per line (1122-ADAPT): upstream's principle — probe everything
 * whose code a SuperChunk shortcut replaces or bypasses — is preserved, but which 1.12.2 classes a
 * future shortcut will bypass is not uniquely determined by the 1.21 list. The class is not
 * registered as a mixin in this batch; {@code priority = Integer.MAX_VALUE} is kept verbatim.
 * Upstream's full 1.21 target list is preserved in the comment block after the annotation for
 * diffing against this transcription.
 */
@Mixin(targets = {
        // biome lookup (BiomeManager + quart/fiddle caches, cell path)
        "net.minecraft.world.biome.BiomeProvider",
        "net.minecraft.world.biome.BiomeCache",
        "net.minecraft.world.biome.Biome",
        // the GenLayer stack behind BiomeProvider (the 1.12.2 climate/biome selection proper)
        "net.minecraft.world.gen.layer.GenLayer",
        "net.minecraft.world.gen.layer.GenLayerZoom",
        "net.minecraft.world.gen.layer.IntCache",
        // the region lookup that does not create files (ExistingRegionFiles)
        "net.minecraft.world.chunk.storage.RegionFileCache",
        "net.minecraft.world.chunk.storage.RegionFile",
        "net.minecraft.world.chunk.storage.AnvilChunkLoader",
        "net.minecraft.world.gen.ChunkProviderServer",
        // flat world fill (FlatFill) and its generator-side state
        "net.minecraft.world.gen.ChunkProviderFlat",
        "net.minecraft.world.gen.FlatGeneratorInfo",
        // chunk construction the primer fill feeds (palette packing, counters, heightmap)
        "net.minecraft.world.chunk.ChunkPrimer",
        "net.minecraft.world.chunk.Chunk",
        "net.minecraft.world.chunk.storage.ExtendedBlockStorage",
        "net.minecraft.world.chunk.BlockStateContainer",
        "net.minecraft.util.BitArray",
        // generators whose whole-method replicas / ore runs exist in 1.12.2 form
        "net.minecraft.world.gen.ChunkGeneratorOverworld",
        "net.minecraft.world.gen.ChunkGeneratorHell",
        "net.minecraft.world.gen.ChunkGeneratorEnd",
        "net.minecraft.world.gen.feature.WorldGenMinable",
        "net.minecraft.world.World",
        // structure template reads the ore-vein/structure replicas touch
        "net.minecraft.world.gen.structure.template.Template",
        "net.minecraft.world.gen.structure.template.TemplateManager",
        // the End island noise copy (1.12.2 name)
        "net.minecraft.world.gen.NoiseGeneratorSimplex"
}, priority = Integer.MAX_VALUE)
public abstract class MixinProbeBiomeLookup {
}

/*
 * Upstream (1.21) target list, transcribed verbatim for reference:
 *
 * "net.minecraft.world.level.biome.BiomeManager",
 * "net.minecraft.world.level.chunk.storage.RegionFileStorage",
 * "net.minecraft.world.level.chunk.storage.RegionFile",
 * "net.minecraft.world.level.levelgen.placement.BiomeFilter",
 * "net.minecraft.world.level.biome.Climate$ParameterList",
 * "net.minecraft.world.level.biome.Climate$RTree",
 * "net.minecraft.world.level.biome.Climate$RTree$Node",
 * "net.minecraft.world.level.biome.Climate$RTree$SubTree",
 * "net.minecraft.world.level.biome.Climate$RTree$Leaf",
 * "net.minecraft.world.level.levelgen.XoroshiroRandomSource",
 * "net.minecraft.world.level.levelgen.XoroshiroRandomSource$XoroshiroPositionalRandomFactory",
 * "net.minecraft.world.level.levelgen.Xoroshiro128PlusPlus",
 * "net.minecraft.world.level.biome.Climate$TargetPoint",
 * "net.minecraft.world.level.biome.Climate$Parameter",
 * "net.minecraft.world.level.biome.Climate$Sampler",
 * "net.minecraft.world.level.levelgen.feature.OreFeature",
 * "net.minecraft.server.level.WorldGenRegion",
 * "net.minecraft.world.level.chunk.ChunkAccess",
 * "net.minecraft.world.level.chunk.ProtoChunk",
 * "net.minecraft.world.level.chunk.LevelChunk",
 * "net.minecraft.world.level.chunk.ImposterProtoChunk",
 * "net.minecraft.world.level.chunk.LevelChunkSection",
 * "net.minecraft.world.level.levelgen.structure.templatesystem.TagMatchTest",
 * "net.minecraft.world.level.levelgen.structure.templatesystem.BlockMatchTest",
 * "net.minecraft.world.level.levelgen.structure.templatesystem.BlockStateMatchTest",
 * "net.minecraft.world.level.levelgen.structure.templatesystem.AlwaysTrueTest",
 * "net.minecraft.world.level.levelgen.SurfaceSystem",
 * "net.minecraft.world.level.levelgen.SurfaceSystem$1",
 * "net.minecraft.world.level.levelgen.SurfaceRules$Context",
 * "net.minecraft.world.level.levelgen.SurfaceRules$SequenceRuleSource",
 * "net.minecraft.world.level.levelgen.SurfaceRules$SequenceRule",
 * "net.minecraft.world.level.levelgen.SurfaceRules$TestRuleSource",
 * "net.minecraft.world.level.levelgen.SurfaceRules$TestRule",
 * "net.minecraft.world.level.levelgen.SurfaceRules$BlockRuleSource",
 * "net.minecraft.world.level.levelgen.SurfaceRules$StateRule",
 * "net.minecraft.world.level.levelgen.SurfaceRules$NotConditionSource",
 * "net.minecraft.world.level.levelgen.SurfaceRules$NotCondition",
 * "net.minecraft.world.level.levelgen.SurfaceRules$VerticalGradientConditionSource",
 * "net.minecraft.world.level.levelgen.SurfaceRules$VerticalGradientConditionSource$1VerticalGradientCondition",
 * "net.minecraft.world.level.levelgen.SurfaceRules$AbovePreliminarySurface",
 * "net.minecraft.world.level.levelgen.SurfaceRules$Context$AbovePreliminarySurfaceCondition",
 * "net.minecraft.world.level.levelgen.SurfaceRules$LazyYCondition",
 * "net.minecraft.world.level.levelgen.SurfaceRules$LazyCondition",
 * "net.minecraft.world.level.levelgen.SurfaceRules$BiomeConditionSource$1BiomeCondition",
 * "net.minecraft.world.level.levelgen.SurfaceRules$StoneDepthCheck",
 * "net.minecraft.world.level.levelgen.SurfaceRules$StoneDepthCheck$1StoneDepthCondition",
 * "net.minecraft.world.level.levelgen.SurfaceRules$Bandlands",
 * "net.minecraft.world.level.levelgen.SurfaceRules$BiomeConditionSource",
 * "net.minecraft.world.level.levelgen.SurfaceRules$YConditionSource",
 * "net.minecraft.world.level.levelgen.SurfaceRules$WaterConditionSource",
 * "net.minecraft.world.level.levelgen.SurfaceRules$WaterConditionSource$1WaterCondition",
 * "net.minecraft.world.level.levelgen.SurfaceRules$NoiseThresholdConditionSource",
 * "net.minecraft.world.level.levelgen.SurfaceRules$NoiseThresholdConditionSource$1NoiseThresholdCondition",
 * "net.minecraft.world.level.levelgen.SurfaceRules$Steep",
 * "net.minecraft.world.level.levelgen.SurfaceRules$Hole",
 * "net.minecraft.world.level.levelgen.SurfaceRules$Temperature",
 * "net.minecraft.world.level.levelgen.SurfaceRules$Context$HoleCondition",
 * "net.minecraft.world.level.levelgen.SurfaceRules$Context$SteepMaterialCondition",
 * "net.minecraft.world.level.levelgen.SurfaceRules$Context$TemperatureHelperCondition",
 * "net.minecraft.world.level.levelgen.SurfaceRules$LazyXZCondition",
 * "net.minecraft.core.Holder$Reference",
 * "net.minecraft.world.level.levelgen.DensityFunctions$EndIslandDensityFunction",
 * "net.minecraft.world.level.levelgen.synth.SimplexNoise",
 * "net.minecraft.world.level.levelgen.FlatLevelSource",
 * "net.minecraft.world.level.levelgen.Aquifer$1",
 * "net.minecraft.world.level.levelgen.placement.PlacedFeature",
 * "net.minecraft.world.level.levelgen.placement.PlacementFilter",
 * "net.minecraft.world.level.levelgen.placement.RepeatingPlacement",
 * "net.minecraft.world.level.levelgen.placement.InSquarePlacement",
 * "net.minecraft.world.level.levelgen.placement.HeightmapPlacement",
 * "net.minecraft.world.level.levelgen.placement.HeightRangePlacement",
 * "net.minecraft.world.level.levelgen.placement.RandomOffsetPlacement",
 * "net.minecraft.world.level.levelgen.Heightmap",
 * "net.minecraft.world.level.chunk.PalettedContainer",
 * "net.minecraft.world.level.chunk.HashMapPalette",
 * "net.minecraft.world.level.levelgen.NoiseChunk",
 * "net.minecraft.world.level.levelgen.Beardifier",
 * "net.minecraft.world.level.levelgen.Aquifer$NoiseBasedAquifer",
 * "net.minecraft.world.level.levelgen.material.MaterialRuleList",
 * "net.minecraft.world.level.levelgen.OreVeinifier",
 * "net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator",
 * "net.minecraft.util.ClassInstanceMultiMap",
 * "net.minecraft.world.level.levelgen.structure.pools.JigsawPlacement$Placer"
 */
