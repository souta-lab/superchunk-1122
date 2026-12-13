package dev.superchunk.mixin.worldgen;

import dev.superchunk.worldgen.GeneratorRandoms;
import net.minecraft.world.gen.ChunkGeneratorFlat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.Random;

/**
 * §2-26: ChunkGeneratorFlat's constructor builds its seeded generator random
 * ({@code this.rand = new Random(seed)}); the construction is
 * redirected through {@link GeneratorRandoms} so the instance is a
 * bit-identical {@code FastRandom} from the first draw (several
 * generators draw during construction itself, so a post-construction
 * field swap would start the series at the wrong offset).
 */
@Mixin(ChunkGeneratorFlat.class)
public abstract class ChunkGeneratorFlatFastRandomMixin {

    @Redirect(method = "<init>(Lnet/minecraft/world/World;JZLjava/lang/String;)V",
            at = @At(value = "NEW", target = "java/util/Random"), require = 1)
    private Random superchunk$fastRandomSeeded(long seed) {
        return GeneratorRandoms.seeded(seed);
    }
}
