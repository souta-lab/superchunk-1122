package dev.superchunk.worldgen.details.surface;

// 1122-ADAPT: seam for the unported 1.21-era Y-condition accessor. Only the face DeepSurfaceRules
// uses is carried; wiring-pass Y-condition impls implement this (and ConditionSource1122). The
// anchor reads onto the HeightAnchor1122 seam.
public interface SurfaceYConditionAccess1122 extends ConditionSource1122 {
    int superchunk$surfaceDepthMultiplier();

    boolean superchunk$addStoneDepth();

    HeightAnchor1122 superchunk$anchor();
}
