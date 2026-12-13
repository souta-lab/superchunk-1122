package dev.superchunk.worldgen.details.surface;

import net.minecraft.util.ResourceLocation;

// 1122-ADAPT: seam stand-in for the 1.21 random state. Only the face DeepSurfaceRules.Randoms uses is
// carried: looking up (once per name) the positional factory for a vertical gradient's random name.
public interface RandomState1122 {
    PositionalRandomFactory1122 getOrCreateRandomFactory(ResourceLocation name);
}
