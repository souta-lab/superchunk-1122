package dev.superchunk.worldgen.details.surface;

// 1122-ADAPT: seam stand-in for the 1.21 per-chunk surface-rule context. Opaque to DeepSurfaceRules:
// it is only handed to RuleSource1122.apply. The per-chunk deep-table state lives on the context via
// DeepSurfaceRules.ContextState (see MixinSurfaceContextDeep); filling this seam with a real 1.12.2
// context object is wiring-pass work.
public interface SurfaceContext1122 {
}
