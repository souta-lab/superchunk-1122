package dev.superchunk.mixin.worldgen;

import dev.superchunk.worldgen.FastRandom;
import dev.superchunk.worldgen.GeneratorRandoms;
import net.minecraft.world.gen.MapGenBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.Random;

/**
 * §2-26 companion: {@code MapGenBase.rand} is field-initialised with
 * an unseeded {@code new Random()} (compiled into MapGenBase's own
 * constructor). Redirected to {@link FastRandom}'s unseeded
 * constructor, which mirrors the JDK's uniquifier scheme, so the
 * series stays nondeterministic exactly like vanilla — only the
 * per-call atomic CAS goes away. Structure generators that reseed
 * this field per call ({@code rand.setSeed(...)}) are unaffected:
 * {@code setSeed} math is identical.
 */
@Mixin(MapGenBase.class)
public abstract class MapGenBaseFastRandomMixin {

    @Redirect(method = "<init>", at = @At(value = "NEW", target = "java/util/Random"), require = 1)
    private Random superchunk$fastRandomUnseeded() {
        return GeneratorRandoms.unseeded();
    }
}
