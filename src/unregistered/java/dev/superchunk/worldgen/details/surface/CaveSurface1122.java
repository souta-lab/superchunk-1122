package dev.superchunk.worldgen.details.surface;

// 1122-ADAPT: seam stand-in for the 1.21 stone-depth surface-kind enum. DeepSurfaceRules only ever
// tests FLOOR; CEILING is carried so wiring impls can express the other kind without inventing a name.
public enum CaveSurface1122 {
    FLOOR,
    CEILING
}
