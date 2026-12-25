package dev.superchunk;

import dev.superchunk.server.PendingChunkActivations;
import dev.superchunk.server.PendingEntityLoads;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.entity.Entity;
import net.minecraft.init.Bootstrap;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * q-superchunk-port-0565: deterministic reproduction of the K2 Site C
 * exposure and its two-layer confinement, replacing the
 * PREREG-K2-SiteC live-leg chase.
 *
 * <p>The Site C leg (q-0558, audited by q-0563) proved with a full
 * census of its run.log that in vanilla 1.12.2 {@code forge gen}
 * workloads a PopulatePool worker never re-enters {@code provideChunk}
 * for an unloaded chunk (0 of 2,200 populates), so the off-thread
 * consumption branch of {@code ChunkProviderServerMixin} never fires
 * live: its {@code loadEntOffThread == 0} was the exposure trigger not
 * occurring, not the defence holding. Chasing a rare decoration
 * spillover with seed re-rolls is prohibited, so this test drives the
 * production components directly instead:
 *
 * <ul>
 *   <li><b>OFF arm (exposure)</b>: on a worker thread, the exact
 *       production else-branch statements of the Site C consumption
 *       ({@code recordK2OnLoad(SITEC, false)} then
 *       {@code chunk.onLoad()}) run against a real {@link Chunk} whose
 *       world records every {@code loadEntities} call. Vanilla
 *       {@code Chunk.onLoad} calls {@code world.loadEntities} 16 times
 *       unconditionally, so the exposure quantity Probe 1 counts in
 *       production (one per call, before any defer decision) is
 *       reproduced deterministically: 16 off-thread calls.</li>
 *   <li><b>ON arm (Layer 1)</b>: on a worker thread, the production
 *       defer branch ({@code PendingChunkActivations.offer}) publishes
 *       nothing and runs no {@code onLoad}; the server-thread drain
 *       then runs {@code onLoad} exactly once, on the draining thread,
 *       counted under Site C with zero off-thread delta. Dedup and
 *       the dropped-unloaded path are pinned too.</li>
 *   <li><b>Layer 2</b>: {@link PendingEntityLoads} offered from a
 *       worker thread joins nothing; only the server-thread drain
 *       calls {@code loadEntities}, once, with the still-loaded
 *       entities only.</li>
 *   <li><b>Wiring contract</b>: the mixin code that this test drives
 *       statement-for-statement is pinned against the production
 *       sources and constant pools (Probe 1 counts before the defer
 *       decision; the Site C defer predicate and queue; the tick-head
 *       drain), so the driven statements cannot silently drift away
 *       from the shipped branches.</li>
 * </ul>
 *
 * <p>The fakes are allocation-only: {@code WorldServer} and
 * {@code ChunkProviderServer} instances are created with
 * {@link Unsafe#allocateInstance} (no server bootstrap, no
 * constructors) and the two fields the production code reads are set
 * reflectively. {@code getMinecraftServer()} therefore returns null,
 * which the production {@code SuperChunkDiag.onServerThread} defines
 * as on-thread — the same convention the tick drains use. The chunk,
 * the queues, the counters and {@code Chunk.onLoad} itself are the
 * real production classes.
 */
class K2SiteCDeterministicTest {

    private static final String WORKER = "SuperChunk-Populate-test";

    @BeforeAll
    static void bootstrap() {
        // Real Entity construction (data-manager registration) and
        // Forge event-bus statics need the vanilla bootstrap; it is
        // idempotent and headless-safe.
        Bootstrap.register();
    }

    // ------------------------------------------------------------------
    // OFF arm: the exposure, reproduced deterministically
    // ------------------------------------------------------------------

    @Test
    void offArm_workerThreadOnLoadReachesLoadEntitiesOffThread() throws Exception {
        RecordingWorldServer world = newWorld();
        Chunk chunk = new Chunk(world, 3, 5);
        long siteOffBefore = SuperChunkDiag.onLoadOffThread(SuperChunkDiag.ONLOAD_SITEC);

        // The production OFF sequence (ChunkProviderServerMixin Site C
        // else-branch): count the onLoad under Site C as off-thread,
        // then run it inline on the consuming (worker) thread.
        runOnWorker(() -> {
            SuperChunkDiag.recordK2OnLoad(SuperChunkDiag.ONLOAD_SITEC, false);
            chunk.onLoad();
        });

        // Chunk.onLoad calls world.loadEntities once per entity list
        // (16, unconditional — RFG Chunk.onLoad), all on the worker.
        assertEquals(16, world.loadEntitiesCalls.size(),
                "onLoad must reach loadEntities 16 times: " + world.loadEntitiesCalls);
        for (String call : world.loadEntitiesCalls) {
            assertTrue(call.startsWith(WORKER + ":"),
                    "every loadEntities call must be on the worker thread: " + call);
        }
        assertEquals(siteOffBefore + 1, SuperChunkDiag.onLoadOffThread(SuperChunkDiag.ONLOAD_SITEC));
        // In production each of those 16 calls passes the
        // EntityLoadDeferMixin HEAD inject, whose Probe 1 increments
        // loadEntOffThread once per call before the defer decision
        // (pinned by the wiring contract below): the OFF arm therefore
        // yields loadEntOffThread >= 16 >= 1, the PREREG exposure.
    }

    // ------------------------------------------------------------------
    // ON arm: Layer 1 confinement
    // ------------------------------------------------------------------

    @Test
    void onArm_workerThreadConsumptionDefersAndDrainRunsOnLoadOnServerThread() throws Exception {
        RecordingWorldServer world = newWorld();
        Chunk chunk = new Chunk(world, 7, 9);
        ChunkProviderServer provider = newProvider(chunk);
        PendingChunkActivations queue = PendingChunkActivations.forWorld(world);
        long siteTotalBefore = SuperChunkDiag.onLoadTotal(SuperChunkDiag.ONLOAD_SITEC);
        long siteOffBefore = SuperChunkDiag.onLoadOffThread(SuperChunkDiag.ONLOAD_SITEC);

        // The production defer branch (ChunkProviderServerMixin Site C):
        // off the server thread with the defer flag on, the activation
        // is offered to the per-world queue instead of running inline.
        AtomicBoolean offered = new AtomicBoolean();
        runOnWorker(() -> offered.set(queue.offer(chunk, true, provider, null, null)));
        assertTrue(offered.get(), "first offer for a position must be accepted");
        assertEquals(1, queue.deferred.get());
        assertTrue(world.loadEntitiesCalls.isEmpty(),
                "no onLoad (hence no loadEntities) may run on the worker thread");

        // A second consumption of the same position while pending is
        // deduplicated: onLoad still runs exactly once per lifecycle.
        AtomicBoolean offeredAgain = new AtomicBoolean(true);
        runOnWorker(() -> offeredAgain.set(queue.offer(chunk, true, provider, null, null)));
        assertFalse(offeredAgain.get(), "duplicate offer for a pending position must be refused");
        assertEquals(1, queue.deduped.get());

        // Server-thread drain (WorldServer.tick head in production).
        queue.drain(world);

        assertEquals(16, world.loadEntitiesCalls.size(),
                "drain must run onLoad exactly once (16 loadEntities calls): " + world.loadEntitiesCalls);
        String serverThread = Thread.currentThread().getName();
        for (String call : world.loadEntitiesCalls) {
            assertTrue(call.startsWith(serverThread + ":"),
                    "every drained loadEntities call must be on the server thread: " + call);
        }
        assertEquals(1, queue.drained.get());
        assertTrue(queue.isEmpty());
        assertEquals(siteTotalBefore + 1, SuperChunkDiag.onLoadTotal(SuperChunkDiag.ONLOAD_SITEC),
                "the drained activation is counted under its origin route (Site C)");
        assertEquals(siteOffBefore, SuperChunkDiag.onLoadOffThread(SuperChunkDiag.ONLOAD_SITEC),
                "ON arm: zero off-thread onLoad — the confinement the PREREG asks for");
    }

    @Test
    void onArm_activationDroppedWhenChunkUnloadedBeforeDrain() throws Exception {
        RecordingWorldServer world = newWorld();
        Chunk chunk = new Chunk(world, 11, 13);
        ChunkProviderServer provider = newProvider(chunk);
        PendingChunkActivations queue = PendingChunkActivations.forWorld(world);
        long siteTotalBefore = SuperChunkDiag.onLoadTotal(SuperChunkDiag.ONLOAD_SITEC);

        runOnWorker(() -> queue.offer(chunk, true, provider, null, null));
        // The chunk leaves the provider before the tick head: the
        // deferred activation must be dropped, never run.
        provider.loadedChunks.remove(ChunkPos.asLong(11, 13));
        queue.drain(world);

        assertEquals(1, queue.droppedUnloaded.get());
        assertEquals(0, queue.drained.get());
        assertTrue(world.loadEntitiesCalls.isEmpty());
        assertEquals(siteTotalBefore, SuperChunkDiag.onLoadTotal(SuperChunkDiag.ONLOAD_SITEC));
    }

    // ------------------------------------------------------------------
    // Layer 2: PendingEntityLoads confinement
    // ------------------------------------------------------------------

    @Test
    void layer2_offThreadOfferJoinsEntitiesOnlyAtServerThreadDrain() throws Exception {
        RecordingWorldServer world = newWorld();
        Chunk loaded = new Chunk(world, 0, 0);
        ChunkProviderServer provider = newProvider(loaded);
        setWorldChunkProvider(world, provider);

        TestEntity inLoaded = new TestEntity();
        inLoaded.posX = 8.0D;
        inLoaded.posZ = 8.0D;
        TestEntity inUnloaded = new TestEntity();
        inUnloaded.posX = 168.0D;
        inUnloaded.posZ = 168.0D;

        PendingEntityLoads queue = new PendingEntityLoads();
        AtomicInteger accepted = new AtomicInteger(-1);
        runOnWorker(() -> accepted.set(queue.offer(List.of(inLoaded, inUnloaded))));
        assertEquals(2, accepted.get());
        assertEquals(2, queue.deferred.get());
        assertTrue(world.loadEntitiesCalls.isEmpty(),
                "an off-thread offer must not join entities on the worker thread");

        runOnWorker(() -> accepted.set(queue.offer(List.of(inLoaded))));
        assertEquals(0, accepted.get(), "a pending UUID must be deduplicated");
        assertEquals(1, queue.deduped.get());

        queue.drain(world);

        assertEquals(1, world.loadEntitiesCalls.size(),
                "drain joins the surviving entities in one loadEntities call");
        assertTrue(world.loadEntitiesCalls.get(0)
                        .startsWith(Thread.currentThread().getName() + ":1"),
                "the join must happen on the server thread with exactly the loaded entity: "
                        + world.loadEntitiesCalls);
        assertEquals(1, queue.drained.get());
        assertEquals(1, queue.droppedUnloaded.get(),
                "the entity whose chunk is no longer loaded is dropped and counted");
    }

    // ------------------------------------------------------------------
    // Wiring contract: the driven statements are the shipped statements
    // ------------------------------------------------------------------

    @Test
    void wiring_probeCountsBeforeDeferAndSiteCBranchesStayPinned() throws Exception {
        String deferMixin = source("src/main/java/dev/superchunk/mixin/server/EntityLoadDeferMixin.java");
        int body = deferMixin.indexOf("superchunk$deferLoadEntities");
        int probeCall = deferMixin.indexOf("recordK2LoadEntitiesCall", body);
        int probe1 = deferMixin.indexOf("recordK2LoadEntitiesOffThread", body);
        int deferDecision = deferMixin.indexOf("config().deferEntityLoads()", body);
        assertTrue(probeCall > body && probe1 > probeCall && deferDecision > probe1,
                "Probe 1 (per-call total, then off-thread count) must precede the defer decision");
        assertTrue(deferMixin.contains("PendingEntityLoads") && deferMixin.contains("ci.cancel()"),
                "the defer branch must snapshot into PendingEntityLoads and cancel the call");

        String providerMixin = source("src/main/java/dev/superchunk/mixin/server/ChunkProviderServerMixin.java");
        assertTrue(providerMixin.contains("Thread.currentThread() != this.superchunk$serverThread"),
                "the Site C defer predicate is the off-server-thread test");
        assertTrue(providerMixin.contains("PendingChunkActivations.forWorld"),
                "the Site C defer branch must offer to PendingChunkActivations");
        assertTrue(providerMixin.contains("recordK2OnLoad(SuperChunkDiag.ONLOAD_SITEC"),
                "the inline branch must count its onLoad under Site C");

        String drainMixin = source("src/main/java/dev/superchunk/mixin/server/ChunkActivationDeferMixin.java");
        assertTrue(drainMixin.contains("method = \"tick\"") && drainMixin.contains("PendingChunkActivations.peek")
                        && drainMixin.contains(".drain(world)"),
                "Layer 1 must drain at the head of WorldServer.tick");

        String providerPool = classPool(
                "dev.superchunk.mixin.server.ChunkProviderServerMixin");
        assertTrue(providerPool.contains("PendingChunkActivations"),
                "compiled provider mixin must reference the Layer 1 queue");
        String deferPool = classPool("dev.superchunk.mixin.server.EntityLoadDeferMixin");
        assertTrue(deferPool.contains("recordK2LoadEntitiesOffThread"),
                "compiled defer mixin must carry Probe 1");
    }

    // ------------------------------------------------------------------
    // Fakes and helpers
    // ------------------------------------------------------------------

    /** A WorldServer that records every loadEntities call as "thread:size". */
    public static class RecordingWorldServer extends WorldServer {
        public List<String> loadEntitiesCalls;

        private RecordingWorldServer() {
            super(null, null, null, 0, null);
        }

        @Override
        public void loadEntities(Collection<Entity> entityCollection) {
            this.loadEntitiesCalls.add(
                    Thread.currentThread().getName() + ":" + entityCollection.size());
        }
    }

    /** Minimal concrete Entity; only UUID and position are exercised. */
    public static class TestEntity extends Entity {
        public TestEntity() {
            super(null);
        }

        @Override
        protected void entityInit() {
        }

        @Override
        protected void readEntityFromNBT(NBTTagCompound compound) {
        }

        @Override
        protected void writeEntityToNBT(NBTTagCompound compound) {
        }
    }

    private static RecordingWorldServer newWorld() throws Exception {
        RecordingWorldServer world =
                (RecordingWorldServer) unsafe().allocateInstance(RecordingWorldServer.class);
        Field calls = RecordingWorldServer.class.getField("loadEntitiesCalls");
        calls.setAccessible(true);
        calls.set(world, Collections.synchronizedList(new ArrayList<String>()));
        return world;
    }

    private static ChunkProviderServer newProvider(Chunk... chunks) throws Exception {
        ChunkProviderServer provider =
                (ChunkProviderServer) unsafe().allocateInstance(ChunkProviderServer.class);
        Long2ObjectOpenHashMap<Chunk> loaded = new Long2ObjectOpenHashMap<>();
        for (Chunk chunk : chunks) {
            loaded.put(ChunkPos.asLong(chunk.x, chunk.z), chunk);
        }
        Field field = ChunkProviderServer.class.getField("loadedChunks");
        field.setAccessible(true);
        field.set(provider, loaded);
        return provider;
    }

    private static void setWorldChunkProvider(WorldServer world, ChunkProviderServer provider)
            throws Exception {
        Field field = World.class.getDeclaredField("chunkProvider");
        field.setAccessible(true);
        field.set(world, provider);
    }

    private static void runOnWorker(Runnable body) throws Exception {
        AtomicReference<Throwable> error = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            try {
                body.run();
            } catch (Throwable t) {
                error.set(t);
            }
        }, WORKER);
        worker.start();
        worker.join(60_000L);
        assertFalse(worker.isAlive(), "worker thread must finish");
        if (error.get() != null) {
            throw new AssertionError("worker drive failed", error.get());
        }
    }

    private static Unsafe unsafe() throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (Unsafe) field.get(null);
    }

    private static String source(String path) throws IOException {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }

    private static String classPool(String className) throws IOException {
        byte[] bytes = readClasspathBytes("/" + className.replace('.', '/') + ".class");
        // ISO-8859-1 maps bytes 1:1 to chars, so ASCII constant-pool
        // UTF-8 entries stay searchable as substrings.
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }

    private static byte[] readClasspathBytes(String resource) throws IOException {
        try (InputStream in = K2SiteCDeterministicTest.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IOException("missing classpath resource " + resource);
            }
            return in.readAllBytes();
        }
    }
}
