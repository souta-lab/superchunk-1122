package dev.superchunk.worldgen;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Verifies {@link ThreadLocalWorldRandom} and {@code worldgen.WorldSetRandomSeedMixin}
 * (q-superchunk-port-0599 seat 1 / q-superchunk-port-0601).
 */
class ThreadLocalWorldRandomTest {

    private static final long CENSUS_SEED = 2121213L;
    private static final int VILLAGE_DISTANCE = 32;
    private static final int VILLAGE_MIN_SEPARATION = 8;
    private static final int VILLAGE_SALT = 10387312;
    private static final int SCATTERED_SALT = 14357617;
    private static final int MONUMENT_SALT = 10387313;
    private static final int MANSION_SALT = 10387319;

    @AfterEach
    void tearDown() {
        ThreadLocalWorldRandom.clearThreadState();
    }

    /** Exact vanilla {@code MapGenVillage.canSpawnStructureAtCoords} coordinate roll. */
    private static long villageChunkInCell(int cellX, int cellZ, long worldSeed) {
        Random rand = ThreadLocalWorldRandom.setRandomSeed(cellX, cellZ, worldSeed, VILLAGE_SALT);
        int k = cellX * VILLAGE_DISTANCE + rand.nextInt(VILLAGE_DISTANCE - VILLAGE_MIN_SEPARATION);
        int l = cellZ * VILLAGE_DISTANCE + rand.nextInt(VILLAGE_DISTANCE - VILLAGE_MIN_SEPARATION);
        return packChunk(k, l);
    }

    /** Exact vanilla {@code MapGenVillage.canSpawnStructureAtCoords} check for a chunk. */
    private static boolean isVanillaVillageCandidate(int chunkX, int chunkZ, long worldSeed) {
        int i = chunkX;
        int j = chunkZ;
        if (chunkX < 0) {
            chunkX -= VILLAGE_DISTANCE - 1;
        }
        if (chunkZ < 0) {
            chunkZ -= VILLAGE_DISTANCE - 1;
        }
        int cellX = chunkX / VILLAGE_DISTANCE;
        int cellZ = chunkZ / VILLAGE_DISTANCE;
        Random rand = ThreadLocalWorldRandom.setRandomSeed(cellX, cellZ, worldSeed, VILLAGE_SALT);
        int targetX = cellX * VILLAGE_DISTANCE + rand.nextInt(VILLAGE_DISTANCE - VILLAGE_MIN_SEPARATION);
        int targetZ = cellZ * VILLAGE_DISTANCE + rand.nextInt(VILLAGE_DISTANCE - VILLAGE_MIN_SEPARATION);
        return i == targetX && j == targetZ;
    }

    private static long packChunk(int x, int z) {
        return (((long) x) << 32) | (z & 0xFFFFFFFFL);
    }

    @Test
    void vanillaCellZeroVillageDeterministicSolutionIsOnly10_19() {
        List<String> hits = new ArrayList<>();
        for (int cx = 0; cx < VILLAGE_DISTANCE; cx++) {
            for (int cz = 0; cz < VILLAGE_DISTANCE; cz++) {
                if (isVanillaVillageCandidate(cx, cz, CENSUS_SEED)) {
                    hits.add(cx + "," + cz);
                }
            }
        }
        assertEquals(1, hits.size(), "cell (0,0) must have exactly one vanilla village candidate");
        assertEquals("10,19", hits.get(0), "seed 2121213 cell (0,0) unique vanilla village is [10,19]");
    }

    @Test
    void matchesVanillaFormulaBitForBitAcrossSaltsAndNegativeCoords() {
        int[] salts = {VILLAGE_SALT, SCATTERED_SALT, MONUMENT_SALT, MANSION_SALT};
        for (int salt : salts) {
            for (int x = -3; x <= 3; x++) {
                for (int z = -3; z <= 3; z++) {
                    long expectedSeed = (long) x * 341873128712L
                            + (long) z * 132897987541L
                            + CENSUS_SEED
                            + (long) salt;
                    assertEquals(expectedSeed, ThreadLocalWorldRandom.computeSeed(x, z, CENSUS_SEED, salt));
                    Random vanilla = new Random(expectedSeed);
                    Random isolated = ThreadLocalWorldRandom.setRandomSeed(x, z, CENSUS_SEED, salt);
                    for (int draw = 0; draw < 8; draw++) {
                        assertEquals(vanilla.nextInt(), isolated.nextInt(),
                                "LCG mismatch at (" + x + "," + z + ") salt=" + salt + " draw=" + draw);
                    }
                }
            }
        }
    }

    @Test
    void eachThreadReceivesIsolatedRandomInstance() throws Exception {
        Random mainFirst = ThreadLocalWorldRandom.setRandomSeed(0, 0, CENSUS_SEED, VILLAGE_SALT);
        Random mainSecond = ThreadLocalWorldRandom.setRandomSeed(1, 1, CENSUS_SEED, SCATTERED_SALT);
        assertSame(mainFirst, mainSecond, "same thread should reuse its thread-local Random");

        AtomicReference<Random> other = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            try {
                other.set(ThreadLocalWorldRandom.setRandomSeed(0, 0, CENSUS_SEED, VILLAGE_SALT));
            } finally {
                ThreadLocalWorldRandom.clearThreadState();
            }
        });
        worker.start();
        worker.join();
        assertNotSame(mainFirst, other.get(),
                "different threads must never share the same Random instance");
    }

    @Test
    void parallelStructureSeedCallsReturnOnlyDeterministicSolutions() throws Exception {
        // Precompute single-threaded golden solutions for cells (-2..2, -2..2).
        final Map<Long, Long> expectedVillageByCell = new HashMap<>();
        final Map<Long, Long> expectedScatteredByCell = new HashMap<>();
        final Map<Long, Long> expectedMonumentByCell = new HashMap<>();
        final Map<Long, Long> expectedMansionByCell = new HashMap<>();
        for (int cx = -2; cx <= 2; cx++) {
            for (int cz = -2; cz <= 2; cz++) {
                long cellKey = packChunk(cx, cz);
                expectedVillageByCell.put(cellKey, villageChunkInCell(cx, cz, CENSUS_SEED));

                Random rScat = ThreadLocalWorldRandom.setRandomSeed(cx, cz, CENSUS_SEED, SCATTERED_SALT);
                expectedScatteredByCell.put(cellKey, packChunk(cx * 32 + rScat.nextInt(24), cz * 32 + rScat.nextInt(24)));

                Random rMon = ThreadLocalWorldRandom.setRandomSeed(cx, cz, CENSUS_SEED, MONUMENT_SALT);
                int mx = cx * 32 + (rMon.nextInt(27) + rMon.nextInt(27)) / 2;
                int mz = cz * 32 + (rMon.nextInt(27) + rMon.nextInt(27)) / 2;
                expectedMonumentByCell.put(cellKey, packChunk(mx, mz));

                Random rMan = ThreadLocalWorldRandom.setRandomSeed(cx, cz, CENSUS_SEED, MANSION_SALT);
                int wx = cx * 80 + (rMan.nextInt(60) + rMan.nextInt(60)) / 2;
                int wz = cz * 80 + (rMan.nextInt(60) + rMan.nextInt(60)) / 2;
                expectedMansionByCell.put(cellKey, packChunk(wx, wz));
            }
        }
        assertEquals(packChunk(10, 19), expectedVillageByCell.get(packChunk(0, 0)).longValue(),
                "golden cell (0,0) village must be [10,19]");

        final int threads = 8;
        final int iterationsPerThread = 2000;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicReference<Throwable> failure = new AtomicReference<>();

        for (int t = 0; t < threads; t++) {
            final int role = t % 4;
            pool.submit(() -> {
                try {
                    start.await();
                    for (int iter = 0; iter < iterationsPerThread; iter++) {
                        int cx = (iter % 5) - 2;
                        int cz = ((iter / 5) % 5) - 2;
                        long cellKey = packChunk(cx, cz);

                        if (role == 0) {
                            long actual = villageChunkInCell(cx, cz, CENSUS_SEED);
                            long expected = expectedVillageByCell.get(cellKey);
                            if (actual != expected) {
                                throw new AssertionError("phantom village at cell (" + cx + "," + cz
                                        + "): expected (" + (int) (expected >> 32) + "," + (int) expected
                                        + ") got (" + (int) (actual >> 32) + "," + (int) actual + ")");
                            }
                        } else if (role == 1) {
                            Random r = ThreadLocalWorldRandom.setRandomSeed(cx, cz, CENSUS_SEED, SCATTERED_SALT);
                            long actual = packChunk(cx * 32 + r.nextInt(24), cz * 32 + r.nextInt(24));
                            long expected = expectedScatteredByCell.get(cellKey);
                            if (actual != expected) {
                                throw new AssertionError("scattered feature mismatch at cell (" + cx + "," + cz + ")");
                            }
                        } else if (role == 2) {
                            Random r = ThreadLocalWorldRandom.setRandomSeed(cx, cz, CENSUS_SEED, MONUMENT_SALT);
                            long actual = packChunk(
                                    cx * 32 + (r.nextInt(27) + r.nextInt(27)) / 2,
                                    cz * 32 + (r.nextInt(27) + r.nextInt(27)) / 2);
                            long expected = expectedMonumentByCell.get(cellKey);
                            if (actual != expected) {
                                throw new AssertionError("ocean monument mismatch at cell (" + cx + "," + cz + ")");
                            }
                        } else {
                            Random r = ThreadLocalWorldRandom.setRandomSeed(cx, cz, CENSUS_SEED, MANSION_SALT);
                            long actual = packChunk(
                                    cx * 80 + (r.nextInt(60) + r.nextInt(60)) / 2,
                                    cz * 80 + (r.nextInt(60) + r.nextInt(60)) / 2);
                            long expected = expectedMansionByCell.get(cellKey);
                            if (actual != expected) {
                                throw new AssertionError("woodland mansion mismatch at cell (" + cx + "," + cz + ")");
                            }
                        }
                    }
                } catch (Throwable e) {
                    failure.compareAndSet(null, e);
                } finally {
                    ThreadLocalWorldRandom.clearThreadState();
                    done.countDown();
                }
            });
        }

        start.countDown();
        assertTrue(done.await(30, TimeUnit.SECONDS), "parallel structure seed workers timed out");
        pool.shutdownNow();
        if (failure.get() != null) {
            fail("parallel setRandomSeed produced non-deterministic structure coordinates", failure.get());
        }
    }

    @Test
    void mixinIsRegisteredAndIsolatesWorldSetRandomSeed() throws Exception {
        String configJson = new String(
                Files.readAllBytes(Paths.get("src/main/resources/mixins.superchunk.json")),
                StandardCharsets.UTF_8);
        assertTrue(configJson.contains("\"worldgen.WorldSetRandomSeedMixin\""),
                "WorldSetRandomSeedMixin must be registered in mixins.superchunk.json");

        String src = new String(
                Files.readAllBytes(Paths.get(
                        "src/main/java/dev/superchunk/mixin/worldgen/WorldSetRandomSeedMixin.java")),
                StandardCharsets.UTF_8);
        assertTrue(src.contains("@Mixin(World.class)"),
                "WorldSetRandomSeedMixin must target net.minecraft.world.World");
        assertTrue(src.contains("method = \"setRandomSeed(III)Ljava/util/Random;\""),
                "WorldSetRandomSeedMixin must inject into World.setRandomSeed(III)Ljava/util/Random;");
        assertTrue(src.contains("at = @At(\"HEAD\")") && src.contains("cancellable = true"),
                "WorldSetRandomSeedMixin must cancel at HEAD so shared World.rand is never mutated");
        assertTrue(src.contains("ThreadLocalWorldRandom.setRandomSeed("),
                "WorldSetRandomSeedMixin must delegate to ThreadLocalWorldRandom.setRandomSeed");
    }
}
