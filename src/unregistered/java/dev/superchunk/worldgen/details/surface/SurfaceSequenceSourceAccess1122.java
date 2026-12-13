package dev.superchunk.worldgen.details.surface;

import java.util.List;

// 1122-ADAPT: seam for the unported 1.21-era sequence-rule accessor (dev.superchunk.mixin sequence
// source access). Only the face DeepSurfaceRules uses is carried; wiring-pass sequence impls
// implement this (and RuleSource1122).
public interface SurfaceSequenceSourceAccess1122 extends RuleSource1122 {
    List<RuleSource1122> superchunk$sequence();
}
