// DETACHED (q-0246 adaptation): 1.12.2 に FlowingFluid / FluidState / getSpread / getSlopeFindDistance / canPassThroughWall が存在しない (流体は BlockDynamicFluid / BlockFluidClassic で流出計算も異なる)ため切り離し。元の 1.21 転写コードは git commit 101c1eb に残っている。
package dev.superchunk.lithium.upstream.mixin.block.fluid.flow;

public abstract class FlowingFluidMixin {
}
