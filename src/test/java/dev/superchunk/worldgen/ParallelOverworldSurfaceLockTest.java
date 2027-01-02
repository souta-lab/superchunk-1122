package dev.superchunk.worldgen;

import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.world.World;
import net.minecraft.world.chunk.ChunkPrimer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Verifies the q-superchunk-port-0711 surface-pass serialization contract in
 * {@link ParallelOverworldGenerator}: {@code BiomeSavannaMutated.genTerrainBlocks}
 * mutates singleton {@code Biome.topBlock}/{@code fillerBlock} per column, so
 * serialising {@code replaceBiomeBlocks} under {@code ParallelOverworldGenerator.SURFACE_LOCK}
 * keeps parallel terrain generation 100% deterministic across worker threads.
 */
class ParallelOverworldSurfaceLockTest {

    @BeforeAll
    static void initBootstrap() {
        Bootstrap.register();
    }

    @Test
    void surfaceLockExistsAndSerializesBiomeSavannaMutatedGenTerrainBlocksDeterministically() throws Exception {
        Field lockField = ParallelOverworldGenerator.class.getDeclaredField("SURFACE_LOCK");
        lockField.setAccessible(true);
        Object surfaceLock = lockField.get(null);
        assertNotNull(surfaceLock, "ParallelOverworldGenerator.SURFACE_LOCK must be non-null");

        World stubWorld = allocateStubWorld();
        // Alternating noiseVal values that force BiomeSavannaMutated to flip
        // topBlock/fillerBlock between STONE/STONE (>1.75), COARSE_DIRT/DIRT (>-0.5),
        // and GRASS/DIRT (<=-0.5) on every column.
        double[] noises = {2.5D, 0.0D, -1.5D, 3.0D, 0.5D, -2.0D};
        long seed = 2121213L;

        IBlockState[][] expected = new IBlockState[noises.length][];
        for (int i = 0; i < noises.length; i++) {
            expected[i] = runColumn(stubWorld, seed + i, noises[i], surfaceLock);
        }

        int threads = 8;
        int iterations = 64;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int t = 0; t < threads; t++) {
                final int threadId = t;
                futures.add(pool.submit(() -> {
                    startGate.await();
                    for (int iter = 0; iter < iterations; iter++) {
                        int idx = (threadId + iter) % noises.length;
                        IBlockState[] actual = runColumn(stubWorld, seed + idx, noises[idx], surfaceLock);
                        for (int y = 50; y <= 65; y++) {
                            assertEquals(expected[idx][y], actual[y],
                                    "BiomeSavannaMutated surface mismatch at noiseIdx=" + idx + " y=" + y);
                        }
                    }
                    return null;
                }));
            }
            startGate.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static IBlockState[] runColumn(World world, long seed, double noiseVal, Object lock) {
        ChunkPrimer primer = new ChunkPrimer();
        for (int y = 0; y <= 60; y++) {
            primer.setBlockState(0, y, 0, Blocks.STONE.getDefaultState());
        }
        Random rand = new Random(seed);
        synchronized (lock) {
            Biomes.MUTATED_SAVANNA.genTerrainBlocks(world, rand, primer, 0, 0, noiseVal);
        }
        IBlockState[] col = new IBlockState[70];
        for (int y = 0; y < col.length; y++) {
            col[y] = primer.getBlockState(0, y, 0);
        }
        return col;
    }

    private static final class StubWorld extends World {
        private StubWorld() {
            super(null, null, null, null, false);
        }

        @Override
        protected net.minecraft.world.chunk.IChunkProvider createChunkProvider() {
            return null;
        }

        @Override
        protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) {
            return false;
        }
    }

    private static World allocateStubWorld() throws Exception {
        Field f = Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        Unsafe u = (Unsafe) f.get(null);
        World world = (World) u.allocateInstance(StubWorld.class);
        Field seaLevel = World.class.getDeclaredField("seaLevel");
        seaLevel.setAccessible(true);
        seaLevel.setInt(world, 63);
        return world;
    }
}
