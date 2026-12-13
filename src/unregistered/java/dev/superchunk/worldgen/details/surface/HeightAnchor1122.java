package dev.superchunk.worldgen.details.surface;

// 1122-ADAPT: seam stand-in for the 1.21 height anchor (Y-condition / vertical-gradient bounds).
// Only the face DeepSurfaceRules uses is carried: resolving the anchor to an absolute Y.
public interface HeightAnchor1122 {
    int resolveY(GenerationContext1122 generation);
}
