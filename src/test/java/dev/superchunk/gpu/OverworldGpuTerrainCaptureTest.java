package dev.superchunk.gpu;

import net.minecraft.init.Bootstrap;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeProvider;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static dev.superchunk.gpu.Mc1122OverworldParams.BIOME_GRID_SIZE;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Parity for the batch-prefetch phase A capture (design
 * SUPERCHUNK-BATCHDESIGN-0035 §1.1/§1.3): re-running the biome grid query
 * into a private array (captureBiomeGrid) must yield exactly the
 * baseHeights/variations that the synchronous path reads out of the
 * generator's shared biomesForGeneration field (extractBiomeHeights),
 * for the same provider and the same chunk position.
 */
class OverworldGpuTerrainCaptureTest {

    /** BiomeProvider's static initializer reads Biomes.*, whose own
     *  initializer refuses to run before Bootstrap ("Accessed Biomes
     *  before Bootstrap!"). Other suites in this repo register it in
     *  their own setup, which masked this when the full suite ran in a
     *  favourable order; register it here so this class is self-contained
     *  regardless of execution order. Bootstrap.register() is idempotent. */
    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    /** Concrete Biome stub: Biome itself is abstract in 1.12.2, so tests
     *  instantiate this minimal subclass carrying the stub properties. */
    private static final class StubBiome extends Biome {
        StubBiome(String name, float baseHeight, float variation) {
            super(new Biome.BiomeProperties(name)
                    .setBaseHeight(baseHeight)
                    .setHeightVariation(variation));
        }
    }

    /** Deterministic provider: grid cell i of chunk (x, z) gets a distinct biome. */
    private static final class StubBiomeProvider extends BiomeProvider {
        int lastX;
        int lastZ;
        int lastWidth;
        int lastHeight;

        StubBiomeProvider() {
            super();
        }

        @Override
        public Biome[] getBiomesForGeneration(Biome[] biomes, int x, int z, int width, int height) {
            lastX = x;
            lastZ = z;
            lastWidth = width;
            lastHeight = height;
            if (biomes == null || biomes.length < width * height) {
                biomes = new Biome[width * height];
            }
            for (int i = 0; i < width * height; i++) {
                biomes[i] = new StubBiome("stub" + i,
                        baseHeight(x, z, i), variation(x, z, i));
            }
            return biomes;
        }

        static float baseHeight(int gridX, int gridZ, int i) {
            return (gridX * 31 + gridZ * 7 + i) / 64.0f;
        }

        static float variation(int gridX, int gridZ, int i) {
            return (gridX * 3 - gridZ * 13 + i * 5) / 128.0f;
        }
    }

    @Test
    void captureMatchesSharedFieldExtraction() {
        StubBiomeProvider provider = new StubBiomeProvider();
        int[][] positions = {{0, 0}, {-3, 7}, {100_037, -250_501}};
        for (int[] pos : positions) {
            int x = pos[0];
            int z = pos[1];

            // Vanilla setBlocksInChunk path: the provider fills the shared
            // field array, then the terrain code extracts from that array.
            Biome[] shared = provider.getBiomesForGeneration(
                    new Biome[BIOME_GRID_SIZE], x * 4 - 2, z * 4 - 2, 10, 10);
            float[] sharedBase = new float[BIOME_GRID_SIZE];
            float[] sharedVar = new float[BIOME_GRID_SIZE];
            OverworldGpuTerrain.extractBiomeHeights(shared, sharedBase, sharedVar);

            // Batch prefetch path: capture into a private array instead.
            float[][] captured = OverworldGpuTerrain.captureBiomeGrid(provider, x, z);

            assertArrayEquals(sharedBase, captured[0], "baseHeights at " + x + "," + z);
            assertArrayEquals(sharedVar, captured[1], "variations at " + x + "," + z);
        }
    }

    @Test
    void captureUsesVanillaGridCoordinates() {
        StubBiomeProvider provider = new StubBiomeProvider();
        float[][] captured = OverworldGpuTerrain.captureBiomeGrid(provider, 5, -9);

        // Same query vanilla makes in setBlocksInChunk: origin x*4-2, z*4-2, 10x10.
        assertEquals(5 * 4 - 2, provider.lastX);
        assertEquals(-9 * 4 - 2, provider.lastZ);
        assertEquals(10, provider.lastWidth);
        assertEquals(10, provider.lastHeight);

        assertEquals(BIOME_GRID_SIZE, captured[0].length);
        assertEquals(BIOME_GRID_SIZE, captured[1].length);
        for (int i = 0; i < BIOME_GRID_SIZE; i++) {
            assertEquals(StubBiomeProvider.baseHeight(18, -38, i), captured[0][i]);
            assertEquals(StubBiomeProvider.variation(18, -38, i), captured[1][i]);
        }
    }

    @Test
    void chunkKeyIsPositionUnique() {
        assertEquals(OverworldGpuTerrain.chunkKey(3, -4), OverworldGpuTerrain.chunkKey(3, -4));
        assertEquals(OverworldGpuTerrain.chunkKey(-1, -1), OverworldGpuTerrain.chunkKey(-1, -1));
        if (OverworldGpuTerrain.chunkKey(3, -4) == OverworldGpuTerrain.chunkKey(-4, 3)
                || OverworldGpuTerrain.chunkKey(0, -1) == OverworldGpuTerrain.chunkKey(-1, 0)) {
            throw new AssertionError("chunkKey must distinguish swapped/sign-flipped positions");
        }
    }
}
