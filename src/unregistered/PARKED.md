# Parked worldgen-details sources (q-0260)

These files were transcribed by q-0244 but are **not compiled and not registered**:
they live outside every Gradle source set on purpose.

Why they are parked:

- The deep-surface cluster (`surface/MixinSurfaceSystemFast`,
  `MixinSurfaceDeepRules`, `MixinSurfaceContextDeep`, `DeepSurfaceRules`,
  `DeepSurfacePass` and the `*1122` rule-framework files) references helper
  classes that do not exist on this branch: `dev.superchunk.worldgen.CeilingDepth`,
  `dev.superchunk.worldgen.BiomeCellLookup`, `dev.superchunk.worldgen.FirstPositionalFloat`,
  `dev.superchunk.worldgen.ForeignHooks`, `dev.superchunk.MixinTargetScan` and
  `dev.superchunk.mixin.ISurfaceRulesContextAccess`. Until those land (another
  lane's surface framework), this cluster cannot be adapted without inventing
  the missing framework.
- The remaining parked mixins target 1.21-only classes/members with no 1.12.2
  counterpart (`MixinBiomeFilterArea`, `MixinBiomeGenerationSettingsMemo`,
  `MixinClimateParameterListFlat`, `MixinClimateSampler` is a marker,
  `MixinProbeBiomeLookup` is a probe, `MixinBiomeManagerQuartCache` had its
  injectors flattened to plain methods and its interface dropped,
  `MixinSurfaceBiomeConditionMemo`, `MixinSurfaceGradientRandom`,
  `MixinSurfaceSystemCellBiome`).

To revive a file: move it back under
`src/main/java/dev/superchunk/worldgen/details/...`, fix its adaptation, and
register it in `src/main/resources/mixins.superchunk.worldgen-details.json`.
