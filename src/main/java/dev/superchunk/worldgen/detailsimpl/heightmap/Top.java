package dev.superchunk.worldgen.detailsimpl.heightmap;

/**
 * A heightmap's highest column value, and a copy of the raw words it was
 * read from.
 *
 * <p>1122-ADAPT: {@code long[] raw} (1.21 bit-packed storage words) ->
 * {@code int[] raw} (1.12.2 {@code Chunk.heightMap} words); a record
 * upstream, a final class here to match this port's Java 8-style sibling
 * files.
 *
 * <p>Extracted from {@code MixinHeightmapTop} during integration
 * (2026-12-13): a nested type of a mixin class cannot be loaded as a
 * regular class at runtime (the mixin package is transformer-reserved),
 * so the data type lives outside the mixin package next to
 * {@link TopHolder}.
 */
public final class Top {

    public final int[] raw;
    public final int highest;

    public Top(int[] raw, int highest) {
        this.raw = raw;
        this.highest = highest;
    }
}
