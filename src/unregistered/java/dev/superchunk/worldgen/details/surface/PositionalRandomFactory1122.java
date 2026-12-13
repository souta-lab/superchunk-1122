package dev.superchunk.worldgen.details.surface;

// 1122-ADAPT: seam stand-in for the 1.21 positional random factory. Opaque to DeepSurfaceRules: it is
// obtained from RandomState1122 and handed to FirstPositionalFloat.testGradient (other-batch
// dependency, kept as an upstream reference in DeepSurfaceRules). How the wiring pass backs this with
// a 1.12.2 Random (per-position seeding) is wiring-pass work.
public interface PositionalRandomFactory1122 {
}
