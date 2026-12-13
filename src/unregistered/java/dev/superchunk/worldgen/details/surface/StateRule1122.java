package dev.superchunk.worldgen.details.surface;

// 1122-ADAPT: seam marker for the 1.21 state rule (its tryApply returns its own block state at any
// position). DeepSurfaceRules upstream identified it by class-name equality; the seam carries the same
// identity as a marker interface. Wiring-pass impls of a block rule source return an impl of this.
public interface StateRule1122 extends SurfaceRule1122 {
}
