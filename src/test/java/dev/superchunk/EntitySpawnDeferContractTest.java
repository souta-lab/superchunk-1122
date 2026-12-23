package dev.superchunk;

import dev.superchunk.config.SuperChunkConfig;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the EntityTracker race structural fix (q-superchunk-port-0473,
 * design sc-fixdesign0470-1221 §3): way A spawn deferral
 * (EntitySpawnDeferMixin + PendingEntitySpawns + drain at WorldServer.tick
 * head), B-lite off-thread track serialization in EntityTrackerSyncMixin,
 * and the worldgen.deferEntitySpawns config flag.
 */
class EntitySpawnDeferContractTest {

    private static String read(String path) throws Exception {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }

    @Test
    void spawnDeferMixinIsRegisteredAndDefersOffThreadSpawns() throws Exception {
        String configJson = read("src/main/resources/mixins.superchunk.json");
        assertTrue(configJson.contains("\"server.EntitySpawnDeferMixin\""));

        String src = read("src/main/java/dev/superchunk/mixin/server/EntitySpawnDeferMixin.java");
        assertTrue(src.contains("@Mixin(WorldServer.class)"));
        assertTrue(src.contains("method = \"spawnEntity\""));
        assertTrue(src.contains("PendingEntitySpawns"));
        assertTrue(src.contains("superchunk$pendingSpawns.offer(entity)"));
        assertTrue(src.contains("cir.setReturnValue(Boolean.TRUE)"));
        assertTrue(src.contains("deferEntitySpawns()"));
        // Drain at WorldServer.tick head, re-entry guarded, chunk re-resolved.
        assertTrue(src.contains("method = \"tick\""));
        assertTrue(src.contains("superchunk$drainingPendingSpawns"));
        assertTrue(src.contains("isChunkLoaded"));
        assertTrue(src.contains("recordDroppedUnloaded()"));
    }

    @Test
    void pendingSpawnsQueueDedupesByUuidAndCounts() throws Exception {
        String src = read("src/main/java/dev/superchunk/server/PendingEntitySpawns.java");
        assertTrue(src.contains("ConcurrentLinkedQueue"));
        assertTrue(src.contains("getUniqueID()"));
        assertTrue(src.contains("deduped"));
        assertTrue(src.contains("recordDrained()"));
        assertTrue(src.contains("recordDroppedUnloaded()"));
    }

    @Test
    void trackerSyncMixinCarriesBliteLockAndUpdatedComment() throws Exception {
        String src = read("src/main/java/dev/superchunk/mixin/server/EntityTrackerSyncMixin.java");
        assertTrue(src.contains("method = \"tick\""));
        assertTrue(src.contains("track(Lnet/minecraft/entity/Entity;)V"));
        assertTrue(src.contains("ReentrantLock"));
        assertTrue(src.contains("superchunk$trackLock"));
        // The comment must not let a future reader treat the entries swap as
        // the fix (the 0468 misread this design guards against).
        assertTrue(src.contains("must not be read as one"));
        assertTrue(src.contains("ObjectOpenHashSet"));
        // CleanMix 0.10.0 does not reliably merge non-static @Unique field
        // initializers into EntityTracker.<init> (q-superchunk-port-0497);
        // sync fields must be explicitly initialized in <init> and lazily
        // guarded, never field-initializer-only.
        assertFalse(src.contains("superchunk$trackLock = new ReentrantLock()"));
        assertFalse(src.contains("superchunk$offThreadTrackCount = new AtomicLong()"));
        assertFalse(src.contains("ThreadLocal.withInitial"));
        assertTrue(src.contains("superchunk$ensureSyncFields()"));
    }

    @Test
    void deferFlagDefaultsOnParsesAndCanBeTurnedOff() {
        assertTrue(SuperChunkConfig.defaults().deferEntitySpawns());

        Properties off = new Properties();
        off.setProperty("worldgen.deferEntitySpawns", "false");
        assertFalse(SuperChunkConfig.fromProperties(off).deferEntitySpawns());

        Properties on = new Properties();
        on.setProperty("worldgen.deferEntitySpawns", "true");
        assertTrue(SuperChunkConfig.fromProperties(on).deferEntitySpawns());
    }
}
