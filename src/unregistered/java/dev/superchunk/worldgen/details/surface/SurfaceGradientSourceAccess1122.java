package dev.superchunk.worldgen.details.surface;

import net.minecraft.util.ResourceLocation;

// 1122-ADAPT: seam for the unported 1.21-era vertical-gradient condition accessor. Only the face
// DeepSurfaceRules uses is carried; wiring-pass gradient impls implement this (and
// ConditionSource1122). The bounds read onto HeightAnchor1122; the random name stays the 1.12.2
// ResourceLocation.
public interface SurfaceGradientSourceAccess1122 extends ConditionSource1122 {
    HeightAnchor1122 superchunk$trueAtAndBelow();

    HeightAnchor1122 superchunk$falseAtAndAbove();

    ResourceLocation superchunk$randomName();
}
