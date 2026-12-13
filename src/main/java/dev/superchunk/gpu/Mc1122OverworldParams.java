package dev.superchunk.gpu;

import dev.superchunk.worldgen.FastRandom;

import java.util.Objects;
import java.util.Random;

/**
 * Pure-Java data model for Minecraft 1.12.2 Overworld terrain generation parameters and packed
 * octave permutation/offset tables.
 *
 * <p>Packed octave layout (56 octaves total, 15,680 bytes):
 * <ul>
 *   <li>[ 0..15] {@code minLimitPerlinNoise} (16 octaves)</li>
 *   <li>[16..31] {@code maxLimitPerlinNoise} (16 octaves)</li>
 *   <li>[32..39] {@code mainPerlinNoise} (8 octaves)</li>
 *   <li>[40..55] {@code depthNoise} (16 octaves)</li>
 * </ul>
 */
public final class Mc1122OverworldParams {

    public static final int TOTAL_OCTAVES = 56;
    public static final int MIN_LIMIT_OFFSET = 0;
    public static final int MIN_LIMIT_OCTAVES = 16;
    public static final int MAX_LIMIT_OFFSET = 16;
    public static final int MAX_LIMIT_OCTAVES = 16;
    public static final int MAIN_OFFSET = 32;
    public static final int MAIN_OCTAVES = 8;
    public static final int DEPTH_OFFSET = 40;
    public static final int DEPTH_OCTAVES = 16;

    public static final int HEIGHTMAP_SIZE = 5 * 33 * 5; // 825
    public static final int PRIMER_SIZE = 16 * 256 * 16; // 65536
    public static final int BIOME_GRID_SIZE = 10 * 10;   // 100

    private Mc1122OverworldParams() {
    }

    /**
     * Mirror of vanilla 1.12.2 {@code ChunkGeneratorSettings} fields used in
     * {@code generateHeightmap} and {@code setBlocksInChunk}.
     */
    public record Settings(
            float coordinateScale,
            float heightScale,
            float upperLimitScale,
            float lowerLimitScale,
            float depthNoiseScaleX,
            float depthNoiseScaleZ,
            float mainNoiseScaleX,
            float mainNoiseScaleY,
            float mainNoiseScaleZ,
            float baseSize,
            float stretchY,
            float biomeDepthWeight,
            float biomeDepthOffset,
            float biomeScaleWeight,
            float biomeScaleOffset,
            int seaLevel,
            boolean amplified
    ) {
        public static Settings vanillaDefault() {
            return new Settings(
                    684.412F, 684.412F,
                    512.0F, 512.0F,
                    200.0F, 200.0F,
                    80.0F, 160.0F, 80.0F,
                    8.5F, 12.0F,
                    1.0F, 0.0F,
                    1.0F, 0.0F,
                    63, false
            );
        }

        public static Settings vanillaAmplified() {
            Settings d = vanillaDefault();
            return new Settings(
                    d.coordinateScale, d.heightScale,
                    d.upperLimitScale, d.lowerLimitScale,
                    d.depthNoiseScaleX, d.depthNoiseScaleZ,
                    d.mainNoiseScaleX, d.mainNoiseScaleY, d.mainNoiseScaleZ,
                    d.baseSize, d.stretchY,
                    d.biomeDepthWeight, d.biomeDepthOffset,
                    d.biomeScaleWeight, d.biomeScaleOffset,
                    d.seaLevel, true
            );
        }
    }

    /**
     * Packed permutation bytes ({@code 56 * 256}) and {@code xCoord/yCoord/zCoord} offsets
     * ({@code 56 * 3}) for the 4 Overworld octave noise generators, together with widened
     * doubled permutation and gradient lookup tables for the CPU path.
     */
    public static final class OctaveTables {
        private static final double[] GRAD_X = {1.0, -1.0, 1.0, -1.0, 1.0, -1.0, 1.0, -1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, -1.0, 0.0};
        private static final double[] GRAD_Y = {1.0, 1.0, -1.0, -1.0, 0.0, 0.0, 0.0, 0.0, 1.0, -1.0, 1.0, -1.0, 1.0, -1.0, 1.0, -1.0};
        private static final double[] GRAD_Z = {0.0, 0.0, 0.0, 0.0, 1.0, 1.0, -1.0, -1.0, 1.0, 1.0, -1.0, -1.0, 0.0, 1.0, 0.0, -1.0};

        private final byte[] perms;
        private final double[] coords;

        /** Per-octave doubled unsigned permutation tables [56][512] (no & 0xFF needed). */
        final int[][] perms512;
        /** Per-octave pre-indexed gradient components [56][512] for branchless 1-hop grad lookup. */
        final double[][] gradX512;
        final double[][] gradY512;
        final double[][] gradZ512;

        public OctaveTables(byte[] perms, double[] coords) {
            if (perms.length != TOTAL_OCTAVES * 256) {
                throw new IllegalArgumentException("Expected " + (TOTAL_OCTAVES * 256) + " perm bytes, got " + perms.length);
            }
            if (coords.length != TOTAL_OCTAVES * 3) {
                throw new IllegalArgumentException("Expected " + (TOTAL_OCTAVES * 3) + " coords, got " + coords.length);
            }
            this.perms = perms;
            this.coords = coords;
            this.perms512 = new int[TOTAL_OCTAVES][512];
            this.gradX512 = new double[TOTAL_OCTAVES][512];
            this.gradY512 = new double[TOTAL_OCTAVES][512];
            this.gradZ512 = new double[TOTAL_OCTAVES][512];
            for (int o = 0; o < TOTAL_OCTAVES; o++) {
                int base = o << 8;
                int[] p = this.perms512[o];
                double[] gx = this.gradX512[o];
                double[] gy = this.gradY512[o];
                double[] gz = this.gradZ512[o];
                for (int i = 0; i < 256; i++) {
                    int v = perms[base + i] & 0xFF;
                    p[i] = v;
                    p[i + 256] = v;
                    int g = v & 15;
                    double x = GRAD_X[g];
                    double y = GRAD_Y[g];
                    double z = GRAD_Z[g];
                    gx[i] = x;
                    gx[i + 256] = x;
                    gy[i] = y;
                    gy[i + 256] = y;
                    gz[i] = z;
                    gz[i + 256] = z;
                }
            }
        }

        public byte[] perms() {
            return perms;
        }

        public double[] coords() {
            return coords;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof OctaveTables other)) return false;
            return Objects.equals(perms, other.perms) && Objects.equals(coords, other.coords);
        }

        @Override
        public int hashCode() {
            return Objects.hash(perms, coords);
        }

        @Override
        public String toString() {
            return "OctaveTables[perms=" + perms + ", coords=" + coords + "]";
        }

        /**
         * Generates the exact vanilla 1.12.2 {@code ChunkGeneratorOverworld} octave tables
         * for {@code worldSeed}, consuming {@link Random} in the exact vanilla constructor order:
         * minLimit(16), maxLimit(16), main(8), surfaceNoise(4 simplex), scaleNoise(10), depth(16).
         */
        public static OctaveTables fromWorldSeed(long worldSeed) {
            // FastRandom wiring (q-superchunk-port-0221): this Random is created,
            // consumed and discarded entirely inside this call on one thread, so
            // the non-atomic LCG is safe here and bit-identical to
            // java.util.Random (FastRandomTest). Vanilla generator-owned Random
            // instances are deliberately NOT replaced; see the q-0221 RESULT.
            Random rand = new FastRandom(worldSeed);
            byte[] perms = new byte[TOTAL_OCTAVES * 256];
            double[] coords = new double[TOTAL_OCTAVES * 3];

            fillOctaves(rand, perms, coords, MIN_LIMIT_OFFSET, MIN_LIMIT_OCTAVES);
            fillOctaves(rand, perms, coords, MAX_LIMIT_OFFSET, MAX_LIMIT_OCTAVES);
            fillOctaves(rand, perms, coords, MAIN_OFFSET, MAIN_OCTAVES);
            // Vanilla allocates surfaceNoise (4 simplex) and scaleNoise (10 octaves) before depthNoise.
            skipOctaves(rand, 4);
            skipOctaves(rand, 10);
            fillOctaves(rand, perms, coords, DEPTH_OFFSET, DEPTH_OCTAVES);

            return new OctaveTables(perms, coords);
        }

        private static void fillOctaves(Random rand, byte[] perms, double[] coords, int offset, int count) {
            int[] p = new int[256];
            for (int o = 0; o < count; o++) {
                int slot = offset + o;
                coords[slot * 3] = rand.nextDouble() * 256.0;
                coords[slot * 3 + 1] = rand.nextDouble() * 256.0;
                coords[slot * 3 + 2] = rand.nextDouble() * 256.0;
                for (int i = 0; i < 256; i++) {
                    p[i] = i;
                }
                for (int l = 0; l < 256; l++) {
                    int j = rand.nextInt(256 - l) + l;
                    int k = p[l];
                    p[l] = p[j];
                    p[j] = k;
                }
                int base = slot << 8;
                for (int i = 0; i < 256; i++) {
                    perms[base + i] = (byte) p[i];
                }
            }
        }

        private static void skipOctaves(Random rand, int count) {
            for (int o = 0; o < count; o++) {
                rand.nextDouble();
                rand.nextDouble();
                rand.nextDouble();
                for (int l = 0; l < 256; l++) {
                    rand.nextInt(256 - l);
                }
            }
        }
    }

    /** Computes vanilla 1.12.2 {@code ChunkGeneratorOverworld.biomeWeights[25]}. */
    public static float[] computeBiomeWeights() {
        float[] weights = new float[25];
        for (int i = -2; i <= 2; i++) {
            for (int j = -2; j <= 2; j++) {
                weights[(i + 2) + (j + 2) * 5] = 10.0F / (float) Math.sqrt((float) (i * i + j * j) + 0.2F);
            }
        }
        return weights;
    }
}
