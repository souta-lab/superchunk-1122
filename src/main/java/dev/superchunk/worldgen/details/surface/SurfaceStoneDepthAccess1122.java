package dev.superchunk.worldgen.details.surface;

// 1122-ADAPT: seam for the unported 1.21-era stone-depth check accessor. Only the face
// DeepSurfaceRules uses is carried; wiring-pass stone-depth impls implement this (and
// ConditionSource1122). surfaceType reads onto the CaveSurface1122 seam enum.
public interface SurfaceStoneDepthAccess1122 extends ConditionSource1122 {
    int superchunk$secondaryDepthRange();

    CaveSurface1122 superchunk$surfaceType();

    boolean superchunk$addSurfaceDepth();

    int superchunk$offset();
}
