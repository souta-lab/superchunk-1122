package dev.superchunk.worldgen.details.surface;

// 1122-ADAPT: seam marker for the 1.21 block rule source (binds to a state rule). DeepSurfaceRules
// upstream identified it by class-name equality; the seam carries the same identity as a marker
// interface, and wiring-pass block-rule impls implement this.
public interface BlockRuleSource1122 extends RuleSource1122 {
}
