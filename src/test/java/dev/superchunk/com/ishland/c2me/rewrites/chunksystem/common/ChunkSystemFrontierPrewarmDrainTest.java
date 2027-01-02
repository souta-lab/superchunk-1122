package dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common;

import dev.superchunk.chunkio.PopulatedSaveGuardSupport;
import dev.superchunk.com.ishland.c2me.base.common.scheduler.SchedulingManager;
import dev.superchunk.com.ishland.flowsched.scheduler.ItemHolder;
import dev.superchunk.com.ishland.flowsched.scheduler.StatusAdvancingScheduler;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.IChunkLoader;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraft.world.gen.IChunkGenerator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Behavioral unit tests for the q-superchunk-port-0709 three-seat fix:
 * <ul>
 *   <li><b>Seat A</b>: {@code PopulatedSaveGuardSupport} uses
 *       {@link ChunkSystem#isNeighbourCascadeSettled} for self {@code (0,0)}
 *       as well as neighbours so {@code cascadeSuppressed} dependency-frontier
 *       chunks ({@code cx=34}/{@code cz=23}) are settled without forcing
 *       {@code submitPopulateSingle}.</li>
 *   <li><b>Seat B</b>: {@link ChunkSystem#prewarmSpawnGrid} marks every
 *       25x25 spawn-grid position as prewarmed (clearing
 *       {@code dependencyOnly} and {@code cascadeSuppressed}) even when
 *       {@code createSpawnPosition} already registered or demanded it, and
 *       guarantees populate demand so {@link ChunkSystem#isPopulateOrderReady}
 *       never lets a successor bypass an internal predecessor.</li>
 *   <li><b>only_off=23</b>: {@link ChunkSystem#drainPendingAccessibleForShutdown}
 *       drains all pending {@code ACCESSIBLE} registrations before shutdown
 *       {@code saveChunks(true)} snapshots {@code loadedChunks}.</li>
 * </ul>
 */
class ChunkSystemFrontierPrewarmDrainTest {

    @BeforeAll
    static void initBootstrap() {
        Bootstrap.register();
    }

    @Test
    void seatA_frontierChunkSelfIsSettledAndSaveGuardDoesNotForcePopulate() throws Exception {
        TestHarness h = TestHarness.create();
        long frontierKey = ChunkPos.asLong(34, 4);

        // Register (34, 4) as a dependency-only frontier chunk.
        h.scheduling().demandDependency(frontierKey, ChunkStage.ACCESSIBLE);
        h.drainAllWorkerNonFinalAndMain();

        Chunk frontier = h.loadedChunks.get(frontierKey);
        assertNotNull(frontier, "frontier chunk must be registered in loadedChunks");
        assertFalse(frontier.isTerrainPopulated(), "frontier chunk must remain unpopulated");
        assertFalse(h.system.isPopulated(34, 4),
                "isPopulated must still report false for an unpopulated frontier chunk");
        assertTrue(h.system.isNeighbourCascadeSettled(34, 4),
                "cascadeSuppressed frontier chunk with target < POPULATED must be settled");

        // Running the real save guard decision on the frontier chunk itself must
        // neither skip it nor force submitPopulateSingle on (34, 4).
        String skipReason = PopulatedSaveGuardSupport.superchunk$skipReason(h.world, frontier);
        assertNull(skipReason, "settled frontier chunk must save cleanly with no skip");

        ItemHolder<Long, Chunk, ChunkSystem> holder = h.scheduling().holder(frontierKey);
        assertNotNull(holder);
        assertEquals(ChunkStage.ACCESSIBLE, holder.getTargetStatus(),
                "save guard must not escalate a cascadeSuppressed frontier chunk to POPULATED");
        assertFalse(frontier.isTerrainPopulated(),
                "save guard must not force populate on a dependency-only frontier chunk");
    }

    @Test
    void seatB_prewarmSpawnGridPromotesAlreadyRegisteredAndPendingInternalChunks() throws Exception {
        TestHarness h = TestHarness.create();
        // Spawn (346, 169) -> spawn chunk (21, 10), 25x25 grid cx in [9..33], cz in [-2..22].
        int spawnX = 346;
        int spawnZ = 169;
        long registeredInternalKey = ChunkPos.asLong(16, 8);
        long successorKey = ChunkPos.asLong(16, 9);
        long pendingInternalKey = ChunkPos.asLong(17, 8);
        long outsideFrontierKey = ChunkPos.asLong(34, 10);

        // Simulate createSpawnPosition() causing (16, 8) to register as
        // dependency-only (trapped in cascadeSuppressed) and (17, 8) to be
        // queued as dependency-only before prewarmSpawnGrid() runs.
        h.scheduling().demandDependency(registeredInternalKey, ChunkStage.ACCESSIBLE);
        h.drainAllWorkerNonFinalAndMain();
        h.scheduling().demandDependency(pendingInternalKey, ChunkStage.ACCESSIBLE);

        assertTrue(h.loadedChunks.containsKey(registeredInternalKey),
                "(16,8) must already be registered before prewarmSpawnGrid");
        assertTrue(h.system.isNeighbourCascadeSettled(16, 8),
                "precondition: before prewarm, (16,8) is trapped in cascadeSuppressed");
        assertTrue(h.system.isPopulateOrderReady(successorKey),
                "precondition: before prewarm, trapped (16,8) fails to block successor (16,9)");
        assertTrue(h.scheduling().isDependencyOnly(pendingInternalKey),
                "precondition: before prewarm, pending (17,8) is marked dependencyOnly");

        // Now run prewarmSpawnGrid for the 25x25 spawn region.
        h.system.prewarmSpawnGrid(spawnX, spawnZ);

        // 1. Already-registered (16, 8) must be in prewarmedKeys, cleared from
        //    cascadeSuppressed, have POPULATED demanded, and now block (16, 9).
        assertTrue(h.scheduling().isPrewarmed(registeredInternalKey),
                "already-registered spawn-grid chunk (16,8) must be in prewarmedKeys");
        assertFalse(h.system.isNeighbourCascadeSettled(16, 8),
                "(16,8) must no longer be cascadeSuppressed after prewarmSpawnGrid");
        ItemHolder<Long, Chunk, ChunkSystem> h168 = h.scheduling().holder(registeredInternalKey);
        assertNotNull(h168);
        assertEquals(ChunkStage.POPULATED, h168.getTargetStatus(),
                "already-registered unpopulated spawn-grid chunk (16,8) must receive POPULATED demand");
        assertFalse(h.system.isPopulateOrderReady(successorKey),
                "order gate must now block (16,9) until predecessor (16,8) completes POPULATED");

        // 2. Pending (17, 8) must have dependencyOnly cleared so when it registers,
        //    it is NOT trapped in cascadeSuppressed.
        assertTrue(h.scheduling().isPrewarmed(pendingInternalKey),
                "pending spawn-grid chunk (17,8) must be in prewarmedKeys");
        assertFalse(h.scheduling().isDependencyOnly(pendingInternalKey),
                "prewarmSpawnGrid must clear dependencyOnly for pending spawn-grid chunk (17,8)");
        h.drainAllWorkerNonFinalAndMain();
        assertTrue(h.loadedChunks.containsKey(pendingInternalKey),
                "(17,8) must register cleanly");
        assertFalse(h.system.isNeighbourCascadeSettled(17, 8),
                "(17,8) must not be trapped in cascadeSuppressed on registration");

        // 3. Frontier chunk outside the 25x25 grid ((34, 10)) must remain
        //    non-prewarmed and dependency-only when demanded as a dependency.
        assertFalse(h.scheduling().isPrewarmed(outsideFrontierKey),
                "outside frontier (34,10) must not be marked prewarmed");
        h.scheduling().demandDependency(outsideFrontierKey, ChunkStage.ACCESSIBLE);
        assertTrue(h.scheduling().isDependencyOnly(outsideFrontierKey),
                "outside frontier (34,10) must stay dependencyOnly");
    }

    @Test
    void onlyOff23_shutdownAccessibleDrainRegistersAllPendingFrontierChunks() throws Exception {
        TestHarness h = TestHarness.create();

        // Queue all 23 south-frontier chunks [(12,23)..(34,23)] at ACCESSIBLE
        // and finish only their BASE worker stage so they sit in the MAIN queue
        // (matching g1-run2 at shutdown where generated=676, registered=653).
        for (int cx = 12; cx <= 34; cx++) {
            h.scheduling().demandDependency(ChunkPos.asLong(cx, 23), ChunkStage.ACCESSIBLE);
        }
        while (h.scheduling().executeOne(StatusAdvancingScheduler.TaskFilter.WORKER_NON_FINAL)) {
            // materialize BASE only; do not drain MAIN yet
        }
        assertEquals(0, h.loadedChunks.size(),
                "precondition: none of the 23 frontier chunks are registered yet");
        assertTrue(h.scheduling().hasPendingAccessible(),
                "precondition: scheduler must report pending ACCESSIBLE holders");

        int drained = h.system.drainPendingAccessibleForShutdown();
        assertEquals(23, drained, "all 23 pending MAIN registrations must be drained");
        assertEquals(23, h.loadedChunks.size(),
                "all 23 frontier chunks must be in loadedChunks before saveChunks snapshots it");
        assertFalse(h.scheduling().hasPendingAccessible(),
                "no pending ACCESSIBLE holders may remain after shutdown drain");
        for (int cx = 12; cx <= 34; cx++) {
            assertTrue(h.loadedChunks.containsKey(ChunkPos.asLong(cx, 23)),
                    "frontier chunk (" + cx + ",23) must be registered");
        }
    }

    @Test
    void onlyOff23_shutdownAccessibleDrainAlsoFinishesInFlightBaseAndIgnoresBaseOnlyRing() throws Exception {
        TestHarness h = TestHarness.create();
        long accessibleKey = ChunkPos.asLong(20, 23);
        long baseOnlyRingKey = ChunkPos.asLong(40, 40);

        // One chunk at EMPTY targeting ACCESSIBLE, plus one speculative ring
        // chunk targeting BASE only.
        h.scheduling().demandDependency(accessibleKey, ChunkStage.ACCESSIBLE);
        h.scheduling().demandRing(baseOnlyRingKey, 1, 2);

        assertTrue(h.scheduling().hasPendingAccessible());
        int drained = h.system.drainPendingAccessibleForShutdown(2_000L);
        assertEquals(1, drained, "only the ACCESSIBLE-targeted chunk must be registered");
        assertTrue(h.loadedChunks.containsKey(accessibleKey),
                "in-flight EMPTY->BASE->ACCESSIBLE chunk must finish and register");
        assertFalse(h.loadedChunks.containsKey(baseOnlyRingKey),
                "speculative BASE-only ring chunk must not be registered");
        assertFalse(h.scheduling().hasPendingAccessible());
    }

    // ------------------------------------------------------------------
    // Minimal allocation-only test harness (mirrors K2SiteCDeterministicTest)
    // ------------------------------------------------------------------

    public static class StubWorldServer extends WorldServer {
        private StubWorldServer() {
            super(null, null, null, 0, null);
        }

        @Override
        public void loadEntities(Collection<Entity> entityCollection) {
        }
    }

    private static final class TestHarness {
        final StubWorldServer world;
        final ChunkProviderServer provider;
        final Long2ObjectMap<Chunk> loadedChunks;
        final ChunkSystem system;

        private TestHarness(StubWorldServer world, ChunkProviderServer provider,
                            Long2ObjectMap<Chunk> loadedChunks, ChunkSystem system) {
            this.world = world;
            this.provider = provider;
            this.loadedChunks = loadedChunks;
            this.system = system;
        }

        static TestHarness create() throws Exception {
            Unsafe u = unsafe();
            StubWorldServer world = (StubWorldServer) u.allocateInstance(StubWorldServer.class);
            ChunkProviderServer provider = (ChunkProviderServer) u.allocateInstance(ChunkProviderServer.class);
            Long2ObjectMap<Chunk> loadedChunks = new Long2ObjectOpenHashMap<>();

            setField(World.class, world, "chunkProvider", provider);
            setField(ChunkProviderServer.class, provider, "loadedChunks", loadedChunks);
            setField(ChunkProviderServer.class, provider, "world", world);

            IChunkGenerator stubGen = new IChunkGenerator() {
                @Override
                public Chunk generateChunk(int x, int z) {
                    return new Chunk(world, x, z);
                }

                @Override
                public void populate(int x, int z) {
                }

                @Override
                public boolean generateStructures(Chunk chunkIn, int x, int z) {
                    return false;
                }

                @Override
                public List<Biome.SpawnListEntry> getPossibleCreatures(EnumCreatureType creatureType, BlockPos pos) {
                    return Collections.emptyList();
                }

                @Override
                public BlockPos getNearestStructurePos(World worldIn, String structureName, BlockPos position, boolean findUnexplored) {
                    return null;
                }

                @Override
                public void recreateStructures(Chunk chunkIn, int x, int z) {
                }

                @Override
                public boolean isInsideStructure(World worldIn, String structureName, BlockPos pos) {
                    return false;
                }
            };

            IChunkLoader stubLoader = new IChunkLoader() {
                @Override
                public Chunk loadChunk(World worldIn, int x, int z) {
                    return null;
                }

                @Override
                public void saveChunk(World worldIn, Chunk chunkIn) {
                }

                @Override
                public void saveExtraChunkData(World worldIn, Chunk chunkIn) {
                }

                @Override
                public void chunkTick() {
                }

                @Override
                public void flush() {
                }

                @Override
                public boolean isChunkGeneratedAt(int x, int z) {
                    return false;
                }
            };

            ChunkSystem system = new ChunkSystem(
                    provider, world, stubGen, stubLoader, loadedChunks,
                    new ReentrantLock(), 0, 0);
            return new TestHarness(world, provider, loadedChunks, system);
        }

        SchedulingManager scheduling() throws Exception {
            Field f = ChunkSystem.class.getDeclaredField("scheduling");
            f.setAccessible(true);
            return (SchedulingManager) f.get(this.system);
        }

        void drainAllWorkerNonFinalAndMain() throws Exception {
            SchedulingManager sm = scheduling();
            boolean progressed;
            do {
                progressed = false;
                while (sm.executeOne(StatusAdvancingScheduler.TaskFilter.WORKER_NON_FINAL)) {
                    progressed = true;
                }
                if (sm.drainMain(Integer.MAX_VALUE) > 0) {
                    progressed = true;
                }
            } while (progressed);
        }

        private static Unsafe unsafe() throws Exception {
            Field f = Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            return (Unsafe) f.get(null);
        }

        private static void setField(Class<?> owner, Object target, String name, Object value) throws Exception {
            Field f = owner.getDeclaredField(name);
            f.setAccessible(true);
            f.set(target, value);
        }
    }
}
