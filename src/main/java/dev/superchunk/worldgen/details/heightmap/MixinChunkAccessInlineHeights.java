package dev.superchunk.worldgen.details.heightmap;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.Chunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * SuperChunk: inline world-height methods on the chunk class (extends Lithium's
 * {@code world.inline_height} pattern — which covers only {@code Level}/{@code LevelChunk}
 * — to the class worldgen actually hammers: chunk reads/writes, heightmap queries,
 * section indexing).
 *
 * <p>Vanilla routes {@code getMinBuildHeight()} etc. through
 * {@code levelHeightAccessor → Level → dimensionType() → Holder.value() → minY()} on
 * EVERY call (~10⁵-10⁶/chunk from {@code getBlockState} bounds checks,
 * {@code getSectionIndex}, {@code Heightmap.getFirstAvailable}...). The values are
 * immutable for the life of the instance — vanilla itself freezes the section count at
 * construction — so we capture them once at constructor RETURN (the ctor body itself
 * only uses the accessor directly, never {@code this}-virtual calls: verified).
 *
 * <p>Bit-identical: same values, same arithmetic as the {@code LevelHeightAccessor}
 * defaults. Soft-overrides shadow the interface defaults; the two concrete delegators
 * are wrapped via {@code @WrapMethod} (composes with other mods' wraps, unlike
 * {@code @Overwrite}). {@code getHeightAccessorForGeneration()} (below-zero retrogen)
 * is untouched. Whole mixin is gated load-time by
 * {@code -Dsuperchunk.worldgen.inlineHeights=false} via SuperChunkMixinPlugin.
 *
 * <p><b>1.12.2 transcription notes.</b> 1.12.2 has no {@code ChunkAccess}, no
 * {@code LevelHeightAccessor}, and no minY/height indirection at all: {@link Chunk} is
 * fixed to y in [0, 256) with 16 sections, and vanilla already inlines those constants
 * at its call sites. The upstream capture therefore degenerates to the constants
 * themselves (bottomY = 0, height = 256, topYInclusive = 255), and the section-index
 * arithmetic is transcribed over them verbatim. The methods below are NEW methods on
 * Chunk in 1.12.2 (there are no vanilla delegators to wrap and no interface to
 * implement), kept with upstream's names so a future registration can wire call sites
 * onto them; the two {@code @WrapMethod}s originally kept alongside were removed by
 * the 2026-12-13 firing audit (their target methods do not exist in 1.12.2 — see the
 * note at the capture site below).
 */
// 1122-ADAPT: upstream shadowed the @Final LevelHeightAccessor levelHeightAccessor field and
// captured height/bottomY/topYInclusive from it at <init> RETURN. Neither the field nor any
// accessor object exists on 1.12.2 Chunk; the capture below substitutes the fixed 1.12.2
// constants. If a future 1.12.2 dimension ever varies the world height, this capture is the
// single site to revisit.
@Mixin(Chunk.class)
public abstract class MixinChunkAccessInlineHeights {

    @Unique
    private int superchunk$bottomY;
    @Unique
    private int superchunk$height;
    @Unique
    private int superchunk$topYInclusive;

    @Inject(method = "<init>", at = @At("RETURN"), require = 0)
    private void superchunk$initHeights(CallbackInfo ci) {
        // 1122-ADAPT: levelHeightAccessor.getHeight()/getMinBuildHeight() -> fixed 1.12.2
        // world height (256) and bottom (0).
        this.superchunk$height = 256;
        this.superchunk$bottomY = 0;
        this.superchunk$topYInclusive = this.superchunk$bottomY + this.superchunk$height - 1;
    }

    // FIRING-AUDIT (2026-12-13): the two @WrapMethod handlers that used to sit here
    // (wrapping getMinBuildHeight()I / getHeight()I) were removed. Neither method
    // exists on 1.12.2 Chunk, and MixinExtras wrap annotations receive no refmap
    // entries in this build, so the wraps could never match under the SRG runtime:
    // silently inert since transcription (audit probe: zero hits; the methods'
    // absence is verifiable in the decompiled Chunk sources). The constructor
    // capture above and the added accessor methods below are unaffected; they
    // remain an unwired API surface (no in-tree consumer) and are reported as
    // inert in audit §16.

    // 1122-ADAPT: @Override (LevelHeightAccessor) dropped — the interface does not exist in
    // 1.12.2; bodies below are upstream's verbatim arithmetic over the captured fields.

    public int getMaxBuildHeight() {
        return this.superchunk$topYInclusive + 1;
    }

    public boolean isOutsideBuildHeight(BlockPos pos) {
        int y = pos.getY();
        return y < this.superchunk$bottomY || y > this.superchunk$topYInclusive;
    }

    public boolean isOutsideBuildHeight(int y) {
        return y < this.superchunk$bottomY || y > this.superchunk$topYInclusive;
    }

    public int getSectionIndex(int y) {
        return (y >> 4) - (this.superchunk$bottomY >> 4);
    }

    public int getSectionIndexFromSectionY(int sectionY) {
        return sectionY - (this.superchunk$bottomY >> 4);
    }

    public int getSectionYFromSectionIndex(int sectionIndex) {
        return sectionIndex + (this.superchunk$bottomY >> 4);
    }

    public int getSectionsCount() {
        // == getMaxSection() - getMinSection(), the vanilla default's exact formula
        return ((this.superchunk$topYInclusive >> 4) + 1) - (this.superchunk$bottomY >> 4);
    }

    public int getMinSection() {
        return this.superchunk$bottomY >> 4;
    }

    public int getMaxSection() {
        return (this.superchunk$topYInclusive >> 4) + 1;
    }
}
