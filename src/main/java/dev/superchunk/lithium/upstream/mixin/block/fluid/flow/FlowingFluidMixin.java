// ADAPTED (q-0272 re-review, 2026-12-13): the earlier DETACHED verdict rested
// on the absence of the modern FlowingFluid / FluidState classes, but the
// computation this mixin optimises exists in 1.12.2 as
// BlockDynamicLiquid.getPossibleFlowDirections + getSlopeDistance. The
// upstream meaning (state-cache + BFS replacing the recursive slope search)
// is implemented against those 1.12.2 predicates in
// dev.superchunk.lithium.FluidFlowSearch and
// dev.superchunk.mixin.lithium.BlockDynamicLiquidFlowMixin
// (config: lithium.fluidFlow). This transcription shell stays empty; the
// original 1.21 transcription remains in git commit 101c1eb.
package dev.superchunk.lithium.upstream.mixin.block.fluid.flow;

public abstract class FlowingFluidMixin {
}
