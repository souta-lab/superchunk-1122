package dev.superchunk.worldgen.details.surface;

// 1122-ADAPT: seam for the unported 1.21-era not-condition accessor. Only the face DeepSurfaceRules
// uses is carried; wiring-pass not-condition impls implement this (and ConditionSource1122).
public interface SurfaceNotSourceAccess1122 extends ConditionSource1122 {
    ConditionSource1122 superchunk$target();
}
