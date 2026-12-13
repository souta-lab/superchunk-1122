package dev.superchunk.worldgen.details.surface;

import net.minecraft.world.gen.ChunkGeneratorOverworld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

// 1122-ADAPT: transcribed from upstream dev.superchunk.mixin.MixinSurfaceContextDeep. Upstream implements
// DeepSurfaceRules.ContextState on the 1.21 SurfaceRules.Context (one rule context per chunk), which does
// not exist in 1.12.2. The fields and accessors are transcribed unchanged; the @Mixin target is read onto
// ChunkGeneratorOverworld as the 1.12.2 holder candidate (in a wiring pass this state would live on the
// generator or a per-chunk context object -- 1122-ADAPT: not uniquely determinable from upstream, since
// 1.12.2 has no per-chunk surface-rule context). Not registered as a mixin in this batch.

/** One chunk's {@link DeepSurfaceRules} state, kept on the chunk's rule context. */
@Mixin(ChunkGeneratorOverworld.class)
public abstract class MixinSurfaceContextDeep implements DeepSurfaceRules.ContextState {

    @Unique
    private DeepSurfaceRules.Table superchunk$deepTable;
    @Unique
    private DeepSurfaceRules.Randoms superchunk$deepRandoms;
    @Unique
    private int superchunk$skippedY = Integer.MIN_VALUE;

    @Override
    public DeepSurfaceRules.Table superchunk$deepTable() {
        return this.superchunk$deepTable;
    }

    @Override
    public void superchunk$setDeepTable(DeepSurfaceRules.Table table) {
        this.superchunk$deepTable = table;
    }

    @Override
    public DeepSurfaceRules.Randoms superchunk$deepRandoms() {
        return this.superchunk$deepRandoms;
    }

    @Override
    public void superchunk$setDeepRandoms(DeepSurfaceRules.Randoms randoms) {
        this.superchunk$deepRandoms = randoms;
    }

    @Override
    public int superchunk$skippedY() {
        return this.superchunk$skippedY;
    }

    @Override
    public void superchunk$setSkippedY(int y) {
        this.superchunk$skippedY = y;
    }
}
