package dev.superchunk.scheduler;

import net.minecraft.world.gen.ChunkProviderServer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.IntSupplier;

/**
 * Registry of the per-provider {@link PopulatePool}s used by the
 * parallel-populate wiring in {@code ChunkProviderServerMixin}.
 *
 * <p>pop254 §6 #5: the pools used to live in a static map inside the
 * mixin with {@code PopulatePool.close()} never called from anywhere,
 * so pool threads outlived their world for the rest of the JVM run.
 * The registry lives outside the mixin class on purpose: mixin classes
 * may not carry public static helper methods (a boot-time
 * {@code InvalidMixinException} in the first real run of this fix is
 * what settled that), and the lifecycle owner — {@code SuperChunkMod},
 * on world unload / server stopping — needs a plain class to call.
 */
public final class PopulatePoolRegistry {

    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-Prefetch");

    private static final Map<ChunkProviderServer, PopulatePool> POOLS =
            Collections.synchronizedMap(new WeakHashMap<>());

    private PopulatePoolRegistry() {
    }

    /** The provider's pool, creating it (with {@code threads} workers) on first use. */
    public static PopulatePool getOrCreate(ChunkProviderServer provider, IntSupplier threads) {
        synchronized (POOLS) {
            PopulatePool pool = POOLS.get(provider);
            if (pool == null) {
                pool = new PopulatePool(threads.getAsInt());
                POOLS.put(provider, pool);
            }
            return pool;
        }
    }

    /** The provider's pool or null — peeking must not create threads. */
    public static PopulatePool peek(ChunkProviderServer provider) {
        synchronized (POOLS) {
            return POOLS.get(provider);
        }
    }

    /** Closes and drops the pool registered for {@code provider}, if any (world unload). */
    public static void closeFor(ChunkProviderServer provider) {
        PopulatePool pool;
        synchronized (POOLS) {
            pool = POOLS.remove(provider);
        }
        if (pool != null) {
            closeLogged(pool);
        }
    }

    /** Closes every registered pool (server stopping backstop). */
    public static void closeAll() {
        List<PopulatePool> pools;
        synchronized (POOLS) {
            pools = new ArrayList<>(POOLS.values());
            POOLS.clear();
        }
        for (PopulatePool pool : pools) {
            closeLogged(pool);
        }
    }

    private static void closeLogged(PopulatePool pool) {
        LOGGER.info("Closing populate pool (submitted={}, completed={}, failures={})",
                pool.submitted(), pool.completed(), pool.failures());
        pool.close();
    }
}
