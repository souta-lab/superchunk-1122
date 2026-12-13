package dev.superchunk.worldgen.details.surface;

// 1122-ADAPT: seam stand-in for the 1.21 generation context. Only the two accessors DeepSurfaceRules
// (and HeightAnchor1122 impls) use are carried.
public interface GenerationContext1122 {
    int getMinGenY();

    int getGenDepth();
}
