package dev.superchunk.worldgen.details.surface;

// 1122-ADAPT: seam stand-in for the 1.21 surface-rule source. Only the face DeepSurfaceRules uses is
// carried: binding against a context yields a bound rule. 1.12.2 has no surface-rule tree; the wiring
// pass builds RuleSource1122 impls (sequence / test / block nodes) from whatever 1.12.2 data replaces it.
public interface RuleSource1122 {
    SurfaceRule1122 apply(SurfaceContext1122 context);
}
