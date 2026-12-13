package dev.superchunk.lithium;

/**
 * Lithium {@code math} / {@code math.fast_util} family, re-implemented for
 * 1.12.2 (q-superchunk-port-0241).
 *
 * <p>{@link #sin(float)} / {@link #cos(float)} replicate vanilla 1.12.2
 * {@code MathHelper}'s table lookup exactly — same 65536-entry table
 * construction ({@code (float) Math.sin(i * 2π / 65536)}), same index
 * factor (10430.378F) and the same cos quarter-period offset (16384.0F) —
 * so results are bit-identical to {@code MathHelper.sin/cos} for every
 * input, while avoiding the {@code MathHelper} call indirection in
 * SuperChunk's own hot code. {@link #floor(double)} is the branch-light
 * floor used by Lithium's fast_util: identical semantics to
 * {@code MathHelper.floor(double)} (and {@code Math.floor} for all
 * in-range values), including negative fractions.
 *
 * <p>Original implementation written for this port; the concept (sine
 * lookup table + fast floor) is Lithium's, the code is not a copy.
 */
public final class FastMath {

    private static final float[] SIN_TABLE = new float[65536];

    static {
        for (int i = 0; i < 65536; ++i) {
            SIN_TABLE[i] = (float) Math.sin((double) i * Math.PI * 2.0D / 65536.0D);
        }
    }

    private FastMath() {
    }

    /** Bit-identical to {@code MathHelper.sin(float)} in 1.12.2. */
    public static float sin(float value) {
        return SIN_TABLE[(int) (value * 10430.378F) & 65535];
    }

    /** Bit-identical to {@code MathHelper.cos(float)} in 1.12.2. */
    public static float cos(float value) {
        return SIN_TABLE[(int) (value * 10430.378F + 16384.0F) & 65535];
    }

    /** Same result as {@code MathHelper.floor(double)} for every double. */
    public static int floor(double value) {
        int i = (int) value;
        return value < (double) i ? i - 1 : i;
    }
}
