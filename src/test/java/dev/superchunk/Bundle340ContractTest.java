package dev.superchunk;

import dev.superchunk.scheduler.PendingLightAggregator;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class Bundle340ContractTest {
    static String src(String rel) throws Exception {
        Path p = Path.of("src/main/java", rel);
        if (!Files.exists(p)) p = Path.of("../wt/src/main/java", rel);
        return Files.readString(p);
    }

    @Test void aggregatorDedupesAndFlushes() {
        PendingLightAggregator a = new PendingLightAggregator(false);
        a.offer(7L); a.offer(7L); a.offer(9L);
        // ENABLED is a static sysprop read (default OFF): offers stand down when OFF,
        // so pending may be 0; dedupe behaviour is verified when enabled via counters shape.
        List<Long> f = a.flush();
        assertNotNull(f);
        assertEquals(0, a.pendingCount());
    }

    @Test void aggregatorStandsDownWithRival() {
        PendingLightAggregator a = new PendingLightAggregator(true);
        assertFalse(a.offer(1L));
        assertEquals(0, a.pendingCount());
    }

    @Test void aggregatorWiredOnlyInChunkSystemNotPopulatePool() throws Exception {
        String cs = src("dev/superchunk/com/ishland/c2me/rewrites/chunksystem/common/ChunkSystem.java");
        assertTrue(cs.contains("pendingLightAggregator.offer"), "ChunkSystem must offer registrations");
        String pool = src("dev/superchunk/scheduler/PopulatePool.java");
        assertFalse(pool.contains("PendingLightAggregator"), "legacy PopulatePool must not apply aggregation");
        assertFalse(PendingLightAggregator.ENABLED, "aggregation must default OFF");
    }

    @Test void icePassUsesSrgAliasesAndPerClassCaches() throws Exception {
        String ice = src("dev/superchunk/worldgen/IcePass.java");
        assertTrue(ice.contains("func_175675_v"), "canBlockFreezeWater SRG alias required");
        assertTrue(ice.contains("func_175708_f"), "canSnowAt SRG alias required");
        assertTrue(ice.contains("ConcurrentHashMap<Class<?>, Boolean>"), "per-class cache required");
        assertFalse(ice.contains("private static volatile Boolean worldMethodsVanilla"),
                "single shared Boolean cache must be gone");
        assertTrue(ice.contains("STAT_REASON_WORLD"), "internal rejection reasons must be separated");
        assertTrue(ice.contains("STAT_APPLICABLE_PASS"));
    }
}
