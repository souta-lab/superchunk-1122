package dev.superchunk.worldgen.details.heightmap;

import net.minecraft.world.chunk.Chunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * Keeps {@code OreRuns#highest}'s answer on the heightmap it describes, so it goes when the heightmap does.
 *
 * <p><b>1.12.2 transcription notes.</b> 1.12.2 has no {@code Heightmap} class and no
 * {@code OreRuns}: this port's ore-placement equivalent is
 * {@code dev.superchunk.worldgen.MinableRuns}, which has no cached-top concept yet. The holder
 * therefore targets {@link Chunk} (the class that carries the 1.12.2 heightMap array) and the
 * {@code Top}/{@code TopHolder} pair upstream borrows from {@code OreRuns} is transcribed here
 * as nested types. The accessor names and the "goes when the heightmap does" lifetime argument
 * are upstream's verbatim.
 */
// 1122-ADAPT: upstream's Top carried (long[] raw, int highest) — the raw words of the packed
// 1.21 heightmap bit storage plus its highest getFirstAvailable. 1.12.2's heightMap is a plain
// int[256], so the raw copy is an int[] copy of exactly the words the answer was read from; the
// highest() computation itself (max over getFirstAvailable) is NOT transcribed here because it
// lives in OreRuns, which has no 1.12.2 port in this batch — only the holder half of upstream's
// file is mapped. Whether MinableRuns grows a TopHolder/`highest` consumer is not uniquely
// determined by the upstream code.
@Mixin(Chunk.class)
public abstract class MixinHeightmapTop implements MixinHeightmapTop.TopHolder {

    /** The heightmap cache contract, transcribed from upstream's {@code OreRuns.TopHolder}. */
    public interface TopHolder {

        Top superchunk$top();

        void superchunk$setTop(Top top);
    }

    /**
     * A heightmap's highest column value, and a copy of the raw words it was read from.
     *
     * <p>1122-ADAPT: {@code long[] raw} (1.21 bit-packed storage words) -> {@code int[] raw}
     * (1.12.2 {@code Chunk.heightMap} words); a record upstream, a final class here to match
     * this port's Java 8-style sibling files.
     */
    public static final class Top {

        public final int[] raw;
        public final int highest;

        public Top(int[] raw, int highest) {
            this.raw = raw;
            this.highest = highest;
        }
    }

    @Unique
    private Top superchunk$top;

    @Override
    public Top superchunk$top() {
        return this.superchunk$top;
    }

    @Override
    public void superchunk$setTop(Top top) {
        this.superchunk$top = top;
    }
}
