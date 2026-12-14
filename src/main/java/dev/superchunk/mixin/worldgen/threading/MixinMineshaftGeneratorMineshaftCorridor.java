/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/mixin/threading/MixinMineshaftGeneratorMineshaftCorridor.java
 */
package dev.superchunk.mixin.worldgen.threading;

import dev.superchunk.worldgen.threading.asm.MakeVolatile;
import net.minecraft.world.gen.structure.StructureMineshaftPieces;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

// 1.21 hasPlacedSpider -> 1.12.2 Corridor.hasSpiders (MCP stable_39).
@Mixin(StructureMineshaftPieces.Corridor.class)
public class MixinMineshaftGeneratorMineshaftCorridor {

    @MakeVolatile
    @Shadow private boolean hasSpiders;

}
