package dev.superchunk.worldgen;

import dev.superchunk.gpu.Mc1122CpuReference;
import dev.superchunk.gpu.Mc1122OverworldParams;
import dev.superchunk.gpu.Mc1122OverworldParams.OctaveTables;
import dev.superchunk.gpu.Mc1122OverworldParams.Settings;
import net.minecraft.world.gen.NoiseGeneratorOctaves;
import net.minecraft.world.gen.NoiseGeneratorPerlin;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FastNoiseOctavesTest {

    private static void assertBitExact(double[] expected, double[] actual, String label) {
        assertEquals(expected.length, actual.length, label + " length");
        for (int i = 0; i < expected.length; i++) {
            assertEquals(Double.doubleToRawLongBits(expected[i]), Double.doubleToRawLongBits(actual[i]),
                    label + " bit mismatch at index " + i);
        }
    }

    /** FastNoiseOctaves captured from a live vanilla generator must reproduce it bit-for-bit. */
    @Test
    void matchesRealVanillaNoiseGeneratorOctavesBitForBit() {
        long[] seeds = {123456789L, -4172144997902289642L, 0xCAFE_BABE_1122L};
        int[] octaveCounts = {16, 8, 10, 4};
        for (long seed : seeds) {
            for (int count : octaveCounts) {
                NoiseGeneratorOctaves vanilla = new NoiseGeneratorOctaves(new Random(seed), count);
                FastNoiseOctaves fast = FastNoiseOctaves.fromVanilla(vanilla);
                assertNotNull(fast, "capture failed for seed " + seed + " octaves " + count);
                assertEquals(count, fast.octaves());

                int[][] origins = {{0, 0, 0}, {-400, 16, 12345}, {1_000_003, 0, -999_983}};
                for (int[] o : origins) {
                    // 3D shape (ySize > 1)
                    double[] v3 = vanilla.generateNoiseOctaves(null, o[0], o[1], o[2], 5, 33, 5,
                            684.412, 684.412, 684.412);
                    double[] f3 = fast.generateNoiseOctaves(null, o[0], o[1], o[2], 5, 33, 5,
                            684.412, 684.412, 684.412);
                    assertBitExact(v3, f3, "3D seed=" + seed + " oct=" + count);

                    // 2D shape (ySize == 1) via the dedicated vanilla overload semantics:
                    // compare against the CPU reference oracle on identical tables below,
                    // and against vanilla through generateOctaves2D equivalence of the
                    // ySize==1 dispatch.
                    double[] f2 = fast.generateNoiseOctaves(null, o[0], o[1], o[2], 5, 1, 5,
                            0.005, 0.0, 0.005);
                    double[] f2direct = fast.generateOctaves2D(o[0], o[2], 5, 5, 0.005, 0.005);
                    assertBitExact(f2direct, f2, "2D dispatch seed=" + seed + " oct=" + count);
                }
            }
        }
    }

    /** Table-built instances must match the Mc1122CpuReference oracle bit-for-bit (2D and 3D). */
    @Test
    void matchesCpuReferenceOracleBitForBit() {
        long seed = -4172144997902289642L;
        // Consume the RNG exactly like the vanilla Overworld constructor so the
        // table-built generators line up with real vanilla ones (parity test pattern).
        Random vanillaRand = new Random(seed);
        NoiseGeneratorOctaves vanillaMin = new NoiseGeneratorOctaves(vanillaRand, 16);
        new NoiseGeneratorOctaves(vanillaRand, 16);
        NoiseGeneratorOctaves vanillaMain = new NoiseGeneratorOctaves(vanillaRand, 8);
        new NoiseGeneratorPerlin(vanillaRand, 4);
        new NoiseGeneratorOctaves(vanillaRand, 10);
        NoiseGeneratorOctaves vanillaDepth = new NoiseGeneratorOctaves(vanillaRand, 16);

        OctaveTables tables = OctaveTables.fromWorldSeed(seed);
        Settings s = Settings.vanillaDefault();
        float f = s.coordinateScale();
        float f1 = s.heightScale();

        int[][] coords = {{0, 0}, {-3, 7}, {100_037, -250_501}};
        for (int[] xz : coords) {
            int x = xz[0] * 4;
            int z = xz[1] * 4;

            FastNoiseOctaves depth = FastNoiseOctaves.fromTables(
                    tables, Mc1122OverworldParams.DEPTH_OFFSET, Mc1122OverworldParams.DEPTH_OCTAVES);
            double[] expectedDepth = Mc1122CpuReference.generateOctaves2D(
                    tables, Mc1122OverworldParams.DEPTH_OFFSET, Mc1122OverworldParams.DEPTH_OCTAVES,
                    x, z, 5, 5, s.depthNoiseScaleX(), s.depthNoiseScaleZ());
            assertBitExact(expectedDepth, depth.generateOctaves2D(x, z, 5, 5,
                    s.depthNoiseScaleX(), s.depthNoiseScaleZ()), "depth 2D vs oracle");
            double[] vanillaDepthArr = vanillaDepth.generateNoiseOctaves(null, x, z, 5, 5,
                    s.depthNoiseScaleX(), s.depthNoiseScaleZ(), 0.5);
            assertBitExact(vanillaDepthArr, depth.generateOctaves2D(x, z, 5, 5,
                    s.depthNoiseScaleX(), s.depthNoiseScaleZ()), "depth 2D vs vanilla");

            FastNoiseOctaves main = FastNoiseOctaves.fromTables(
                    tables, Mc1122OverworldParams.MAIN_OFFSET, Mc1122OverworldParams.MAIN_OCTAVES);
            double[] expectedMain = Mc1122CpuReference.generateOctaves3D(
                    tables, Mc1122OverworldParams.MAIN_OFFSET, Mc1122OverworldParams.MAIN_OCTAVES,
                    x, 0, z, 5, 33, 5, f / s.mainNoiseScaleX(), f1 / s.mainNoiseScaleY(), f / s.mainNoiseScaleZ());
            assertBitExact(expectedMain, main.generateOctaves3D(x, 0, z, 5, 33, 5,
                    f / s.mainNoiseScaleX(), f1 / s.mainNoiseScaleY(), f / s.mainNoiseScaleZ()), "main 3D vs oracle");
            double[] vanillaMainArr = vanillaMain.generateNoiseOctaves(null, x, 0, z, 5, 33, 5,
                    f / s.mainNoiseScaleX(), f1 / s.mainNoiseScaleY(), f / s.mainNoiseScaleZ());
            assertBitExact(vanillaMainArr, main.generateOctaves3D(x, 0, z, 5, 33, 5,
                    f / s.mainNoiseScaleX(), f1 / s.mainNoiseScaleY(), f / s.mainNoiseScaleZ()), "main 3D vs vanilla");

            FastNoiseOctaves min = FastNoiseOctaves.fromTables(
                    tables, Mc1122OverworldParams.MIN_LIMIT_OFFSET, Mc1122OverworldParams.MIN_LIMIT_OCTAVES);
            double[] vanillaMinArr = vanillaMin.generateNoiseOctaves(null, x, 0, z, 5, 33, 5, f, f1, f);
            assertBitExact(vanillaMinArr, min.generateOctaves3D(x, 0, z, 5, 33, 5, f, f1, f), "min 3D vs vanilla");
        }
    }

    /** Reused output arrays must be zeroed first, like vanilla (no stale accumulation). */
    @Test
    void reusedOutputArrayIsZeroedLikeVanilla() {
        NoiseGeneratorOctaves vanilla = new NoiseGeneratorOctaves(new Random(42L), 8);
        FastNoiseOctaves fast = FastNoiseOctaves.fromVanilla(vanilla);
        assertNotNull(fast);

        double[] vBuf = new double[5 * 33 * 5];
        double[] fBuf = new double[5 * 33 * 5];
        java.util.Arrays.fill(vBuf, 999.0);
        java.util.Arrays.fill(fBuf, 999.0);
        double[] vOut = vanilla.generateNoiseOctaves(vBuf, 8, 0, -8, 5, 33, 5, 100.0, 100.0, 100.0);
        double[] fOut = fast.generateNoiseOctaves(fBuf, 8, 0, -8, 5, 33, 5, 100.0, 100.0, 100.0);
        assertBitExact(vOut, fOut, "reused buffer");
    }

    /** The air-skipping primer fill must be identical to the reference fill on zeroed primers. */
    @Test
    void airSkippingSetBlocksMatchesReferenceBitForBit() {
        long seed = -4172144997902289642L;
        OctaveTables tables = OctaveTables.fromWorldSeed(seed);
        Settings s = Settings.vanillaDefault();
        float[] weights = Mc1122OverworldParams.computeBiomeWeights();
        Random rand = new Random(777L);
        float[] baseHeights = new float[Mc1122OverworldParams.BIOME_GRID_SIZE];
        float[] heightVars = new float[Mc1122OverworldParams.BIOME_GRID_SIZE];
        for (int i = 0; i < baseHeights.length; i++) {
            baseHeights[i] = rand.nextFloat() * 3.0F - 1.0F;
            heightVars[i] = rand.nextFloat();
        }

        int totalSkipped = 0;
        int[][] chunks = {{0, 0}, {5, -9}, {-123, 456}};
        for (int[] c : chunks) {
            double[] heightMap = Mc1122CpuReference.generateHeightmap(
                    tables, s, weights, c[0], c[1], baseHeights, heightVars, 0);
            char[] ref = new char[Mc1122OverworldParams.PRIMER_SIZE];
            Mc1122CpuReference.setBlocksInChunk(heightMap, s.seaLevel(), (char) 10, (char) 20, ref, 0);
            char[] fast = new char[Mc1122OverworldParams.PRIMER_SIZE];
            totalSkipped += FastNoiseOctaves.setBlocksInChunkAirSkipping(
                    heightMap, s.seaLevel(), (char) 10, (char) 20, fast, 0);
            assertArrayEquals(ref, fast, "primer mismatch at chunk " + c[0] + "," + c[1]);
        }
        assertTrue(totalSkipped > 0, "expected whole-cell air skips on real heightmaps, got 0");

        // All-air-above-sea heightmap: every cell above sea level is skipped,
        // below sea level is ocean — result still identical to the reference.
        double[] flatAir = new double[Mc1122OverworldParams.HEIGHTMAP_SIZE];
        java.util.Arrays.fill(flatAir, -50.0);
        char[] ref = new char[Mc1122OverworldParams.PRIMER_SIZE];
        Mc1122CpuReference.setBlocksInChunk(flatAir, 63, (char) 10, (char) 20, ref, 0);
        char[] fastArr = new char[Mc1122OverworldParams.PRIMER_SIZE];
        int skipped = FastNoiseOctaves.setBlocksInChunkAirSkipping(flatAir, 63, (char) 10, (char) 20, fastArr, 0);
        assertArrayEquals(ref, fastArr, "flat air primer mismatch");
        // wy >= 63 cells: i2=7 contributes j2=7 only (1), i2=8..31 contribute 8 each (192),
        // times 16 column pairs = 3088 whole cells.
        assertEquals(3088, skipped, "flat air whole-cell skip count");

        // Random dense heightmaps stress the near-zero band (no skip decisions there).
        Random dense = new Random(31337L);
        for (int trial = 0; trial < 8; trial++) {
            double[] hm = new double[Mc1122OverworldParams.HEIGHTMAP_SIZE];
            for (int i = 0; i < hm.length; i++) {
                hm[i] = dense.nextDouble() * 4.0 - 2.0;
            }
            char[] r = new char[Mc1122OverworldParams.PRIMER_SIZE];
            Mc1122CpuReference.setBlocksInChunk(hm, 63, (char) 10, (char) 20, r, 0);
            char[] fa = new char[Mc1122OverworldParams.PRIMER_SIZE];
            FastNoiseOctaves.setBlocksInChunkAirSkipping(hm, 63, (char) 10, (char) 20, fa, 0);
            assertArrayEquals(r, fa, "dense random primer mismatch trial " + trial);
        }
    }
}
