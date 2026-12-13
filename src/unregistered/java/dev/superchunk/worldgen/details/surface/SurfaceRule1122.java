package dev.superchunk.worldgen.details.surface;

import net.minecraft.block.state.IBlockState;

// 1122-ADAPT: seam stand-in for the 1.21 surface-rule bound rule (tryApply(int,int,int)). Only the face
// DeepSurfaceRules and MixinSurfaceDeepRules use is carried. Same shape as the private nested
// SurfaceRule1122 in MixinSurfaceDeepRules (upstream BlockState return -> 1.12.2 IBlockState); the wiring
// pass should unify the two (drop the nested duplicate) when the seam is filled with real data.
public interface SurfaceRule1122 {
    IBlockState tryApply(int blockX, int blockY, int blockZ);
}
