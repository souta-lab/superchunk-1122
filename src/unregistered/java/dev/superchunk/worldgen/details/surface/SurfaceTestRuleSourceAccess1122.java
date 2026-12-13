package dev.superchunk.worldgen.details.surface;

// 1122-ADAPT: seam for the unported 1.21-era test-rule accessor. Only the face DeepSurfaceRules uses
// is carried; wiring-pass test-rule impls implement this (and RuleSource1122).
public interface SurfaceTestRuleSourceAccess1122 extends RuleSource1122 {
    ConditionSource1122 superchunk$ifTrue();

    RuleSource1122 superchunk$thenRun();
}
