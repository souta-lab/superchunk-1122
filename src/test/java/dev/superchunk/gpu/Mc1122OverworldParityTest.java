package dev.superchunk.gpu;

import dev.superchunk.gpu.Mc1122NoiseParity.ParityReport;
import dev.superchunk.gpu.Mc1122OverworldParams.OctaveTables;
import dev.superchunk.gpu.Mc1122OverworldParams.Settings;
import net.minecraft.world.gen.NoiseGeneratorOctaves;
import net.minecraft.world.gen.NoiseGeneratorPerlin;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Mc1122OverworldParityTest {

    @Test
    void kernelResourcesLoadAndContainRequiredDirectives() {
        String src = Mc1122KernelSource.loadOverworldProgramSource();
        assertTrue(src.contains("#pragma OPENCL FP_CONTRACT OFF"));
        assertTrue(src.contains("cl_khr_fp64"));
        assertTrue(src.contains("mc1122_overworld_heightmap"));
        assertTrue(src.contains("mc1122_overworld_blocks"));
    }

    @Test
    void batcherCpuFallbackMatchesReferenceBitForBit() {
        OpenCLBackend.shutdown();
        long seed = 123456789012345L;
        Settings settings = Settings.vanillaDefault();
        OctaveTables tables = OctaveTables.fromWorldSeed(seed);
        float[] weights = Mc1122OverworldParams.computeBiomeWeights();
        Mc1122NoiseParity.TestBatch batch = Mc1122NoiseParity.buildTestBatch(seed, 8);

        try (GpuTerrainBatcher batcher = new GpuTerrainBatcher(tables, settings)) {
            assertFalse(batcher.isGpuReady());
            GpuTerrainBatcher.BatchResult res = batcher.generateBatch(
                    batch.chunkCoords(), batch.biomeBaseHeights(), batch.biomeHeightVars(),
                    Mc1122NoiseParity.TEST_STONE_ID, Mc1122NoiseParity.TEST_WATER_ID);
            assertFalse(res.usedGpu());
            assertEquals(8, res.chunkCount());

            for (int c = 0; c < 8; c++) {
                double[] refHm = Mc1122CpuReference.generateHeightmap(
                        tables, settings, weights,
                        batch.chunkCoords()[c * 2], batch.chunkCoords()[c * 2 + 1],
                        batch.biomeBaseHeights(), batch.biomeHeightVars(),
                        c * Mc1122OverworldParams.BIOME_GRID_SIZE);
                char[] refPrimer = new char[Mc1122OverworldParams.PRIMER_SIZE];
                Mc1122CpuReference.setBlocksInChunk(
                        refHm, settings.seaLevel(),
                        Mc1122NoiseParity.TEST_STONE_ID, Mc1122NoiseParity.TEST_WATER_ID,
                        refPrimer, 0);

                double[] actualHm = new double[Mc1122OverworldParams.HEIGHTMAP_SIZE];
                System.arraycopy(res.heightMaps(), c * Mc1122OverworldParams.HEIGHTMAP_SIZE, actualHm, 0, actualHm.length);
                assertArrayEquals(refHm, actualHm);

                char[] actualPrimer = new char[Mc1122OverworldParams.PRIMER_SIZE];
                System.arraycopy(res.primers(), c * Mc1122OverworldParams.PRIMER_SIZE, actualPrimer, 0, actualPrimer.length);
                assertArrayEquals(refPrimer, actualPrimer);
            }
        }
    }

    @Test
    void fp64BitExactParityDefaultOverworld256Chunks() throws Exception {
        ParityReport report = Mc1122NoiseParity.verifyClSourceViaHostC(
                -4172144997902289642L, 256, Settings.vanillaDefault());
        System.out.println(report.summary());
        assertEquals(256L * 825L, report.totalHeightmapSamples());
        assertEquals(256L * 65536L, report.totalBlocks());
        assertEquals(0L, report.heightmapBitMismatches(), "heightmap must be 0-ULP bit-exact in fp64: " + report.summary());
        assertEquals(0L, report.blockMismatches(), "blocks must have 0 mismatches in fp64: " + report.summary());
        assertTrue(report.isBitExact());
    }

    @Test
    void fp64BitExactParityAmplifiedOverworld128Chunks() throws Exception {
        ParityReport report = Mc1122NoiseParity.verifyClSourceViaHostC(
                0xCAFE_BABE_1122L, 128, Settings.vanillaAmplified());
        System.out.println(report.summary());
        assertEquals(128L * 825L, report.totalHeightmapSamples());
        assertEquals(128L * 65536L, report.totalBlocks());
        assertEquals(0L, report.heightmapBitMismatches(), "amplified heightmap must be 0-ULP bit-exact: " + report.summary());
        assertEquals(0L, report.blockMismatches(), "amplified blocks must have 0 mismatches: " + report.summary());
        assertTrue(report.isBitExact());
    }

    @Test
    void cpuReferenceMatchesRealVanillaNoiseGeneratorOctavesBitForBit() {
        long seed = -4172144997902289642L;
        Random vanillaRand = new Random(seed);
        NoiseGeneratorOctaves vanillaMin = new NoiseGeneratorOctaves(vanillaRand, 16);
        NoiseGeneratorOctaves vanillaMax = new NoiseGeneratorOctaves(vanillaRand, 16);
        NoiseGeneratorOctaves vanillaMain = new NoiseGeneratorOctaves(vanillaRand, 8);
        new NoiseGeneratorPerlin(vanillaRand, 4);   // surfaceNoise (exact vanilla RNG consumption)
        new NoiseGeneratorOctaves(vanillaRand, 10); // scaleNoise (exact vanilla RNG consumption)
        NoiseGeneratorOctaves vanillaDepth = new NoiseGeneratorOctaves(vanillaRand, 16);

        OctaveTables tables = OctaveTables.fromWorldSeed(seed);
        Settings s = Settings.vanillaDefault();

        int[][] coords = {{0, 0}, {-3, 7}, {100_037, -250_501}};
        for (int[] xz : coords) {
            int x = xz[0] * 4;
            int z = xz[1] * 4;

            double[] vDepth = vanillaDepth.generateNoiseOctaves(null, x, z, 5, 5, s.depthNoiseScaleX(), s.depthNoiseScaleZ(), 0.5);
            double[] rDepth = Mc1122CpuReference.generateOctaves2D(tables, Mc1122OverworldParams.DEPTH_OFFSET, 16, x, z, 5, 5, s.depthNoiseScaleX(), s.depthNoiseScaleZ());
            assertBitExact(vDepth, rDepth, "depthNoise");

            float f = s.coordinateScale();
            float f1 = s.heightScale();
            double[] vMain = vanillaMain.generateNoiseOctaves(null, x, 0, z, 5, 33, 5, f / s.mainNoiseScaleX(), f1 / s.mainNoiseScaleY(), f / s.mainNoiseScaleZ());
            double[] rMain = Mc1122CpuReference.generateOctaves3D(tables, Mc1122OverworldParams.MAIN_OFFSET, 8, x, 0, z, 5, 33, 5, f / s.mainNoiseScaleX(), f1 / s.mainNoiseScaleY(), f / s.mainNoiseScaleZ());
            assertBitExact(vMain, rMain, "mainPerlinNoise");

            double[] vMin = vanillaMin.generateNoiseOctaves(null, x, 0, z, 5, 33, 5, f, f1, f);
            double[] rMin = Mc1122CpuReference.generateOctaves3D(tables, Mc1122OverworldParams.MIN_LIMIT_OFFSET, 16, x, 0, z, 5, 33, 5, f, f1, f);
            assertBitExact(vMin, rMin, "minLimitPerlinNoise");

            double[] vMax = vanillaMax.generateNoiseOctaves(null, x, 0, z, 5, 33, 5, f, f1, f);
            double[] rMax = Mc1122CpuReference.generateOctaves3D(tables, Mc1122OverworldParams.MAX_LIMIT_OFFSET, 16, x, 0, z, 5, 33, 5, f, f1, f);
            assertBitExact(vMax, rMax, "maxLimitPerlinNoise");
        }
    }

    private static void assertBitExact(double[] expected, double[] actual, String label) {
        assertEquals(expected.length, actual.length, label + " length");
        for (int i = 0; i < expected.length; i++) {
            assertEquals(Double.doubleToRawLongBits(expected[i]), Double.doubleToRawLongBits(actual[i]),
                    label + " bit mismatch at index " + i);
        }
    }

    @Test
    void liveOpenCLParityIfDevicePresent() {
        OpenCLBackend.init(new GpuConfig(true, FpMode.FP64, "", 32, 500, 8, 250, 64));
        try {
            if (!OpenCLBackend.isAvailable()) {
                System.out.println("[OpenCL] No OpenCL ICD/device present on this host; live GPU parity skipped (HostC exact-.cl parity passed).");
                return;
            }
            ParityReport report = Mc1122NoiseParity.verifyOpenCL(42L, 32, Settings.vanillaDefault());
            System.out.println(report.summary());
            assertTrue(report.isBitExact(), "Live OpenCL fp64 parity mismatch: " + report.summary());
        } finally {
            OpenCLBackend.shutdown();
        }
    }
}
