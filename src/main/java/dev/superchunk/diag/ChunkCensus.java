package dev.superchunk.diag;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.WorldServer;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraftforge.fml.common.FMLCommonHandler;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Transcribed from upstream SuperChunk src/main/java/dev/superchunk/diag/ChunkCensus.java
 * (q-superchunk-port-0248, 2026-12-13). Unverified transcription: not compile-checked or
 * runtime-tested yet.
 *
 * <p>Diagnostic: periodic per-dimension chunk census, to distinguish a true unbounded chunk-retention
 * <em>leak</em> (item/loaded counts climb without bound while a player flies straight) from a
 * too-large-but-bounded steady state (counts plateau at the render-distance ring size while MSPT
 * and heap stay flat). Off the hot path entirely — a daemon thread wakes every
 * {@code superchunk.diag.chunkCensusMs} (default 2000) and posts a read-only snapshot task to the
 * server thread.
 *
 * <p>Columns per level (upstream): {@code item} = total chunks the FlowSched chunk system is
 * tracking ({@code itemCount()}); {@code loaded} = {@code getLoadedChunksCount()};
 * {@code ntManaged} = notickvd {@code PlayerNoTickLoader} managed-chunk count; {@code ntPending}
 * = its outstanding spiral-iterator loads. Plus global {@code mspt} and JVM heap.
 * [1.12.2] Only {@code loaded} has a counterpart ({@code ChunkProviderServer.loadedChunks});
 * {@code item} stays -1 (no FlowSched here); {@code ntManaged}/{@code ntPending} read the
 * notickvd NoTickSystem when the module is enabled and stay -1 otherwise. {@code mspt}
 * stays -1.0 (no public average-tick-time accessor).
 *
 * <p>Enabled by default while we chase the fly-straight leak; disable with
 * {@code -Dsuperchunk.diag.chunkCensus=false}.
 */
public final class ChunkCensus {

    private static final Logger LOGGER = LogManager.getLogger(ChunkCensus.class);
    private static final boolean ENABLED =
            Boolean.parseBoolean(System.getProperty("superchunk.diag.chunkCensus", "false"));
    private static final long PERIOD_MS = Long.getLong("superchunk.diag.chunkCensusMs", 2000L);
    private static volatile boolean started = false;

    private ChunkCensus() {
    }

    /** Idempotent; starts one daemon poller that self-idles whenever no server is running. */
    public static void start() {
        if (!ENABLED || started) {
            return;
        }
        started = true;
        Thread t = new Thread(ChunkCensus::loop, "superchunk-chunk-census");
        t.setDaemon(true);
        t.start();
        LOGGER.info("[chunk-census] enabled — every {} ms (disable: -Dsuperchunk.diag.chunkCensus=false)", PERIOD_MS);
    }

    private static void loop() {
        while (true) {
            try {
                Thread.sleep(PERIOD_MS);
                // 1.12.2: no ServerLifecycleHooks; the server instance is a singleton.
                MinecraftServer server = FMLCommonHandler.instance().getMinecraftServerInstance();
                if (server != null && server.isServerRunning()) {
                    // 1.12.2 equivalent of server.execute(Runnable): schedule on the server thread.
                    server.callFromMainThread(() -> {
                        logCensus(server);
                        return null;
                    });
                }
            } catch (InterruptedException e) {
                return;
            } catch (Throwable ignored) {
                // a diagnostic must never take down the server
            }
        }
    }

    private static void logCensus(MinecraftServer server) {
        try {
            Runtime rt = Runtime.getRuntime();
            long usedMB = (rt.totalMemory() - rt.freeMemory()) >> 20;
            long maxMB = rt.maxMemory() >> 20;
            // 1.12.2 MinecraftServer has no getAverageTickTimeNanos() equivalent
            // (the rolling tick-time array is vanilla-internal, no public accessor),
            // so the mspt column stays at the -1 "unmeasured" sentinel here.
            double mspt = -1.0;

            StringBuilder sb = new StringBuilder();
            // 1.12.2: server.worlds is the WorldServer[] (getAllLevels() does not exist).
            for (WorldServer level : server.worlds) {
                if (level == null) {
                    continue;
                }
                // Loaded-chunk count: ChunkProviderServer.loadedChunks (Long2ObjectMap<Chunk>).
                int loaded = -1;
                try {
                    if (level.getChunkProvider() instanceof ChunkProviderServer provider) {
                        loaded = provider.loadedChunks.size();
                    }
                } catch (Throwable ignored) {
                }
                // The upstream item column reads the FlowSched chunk system,
                // which has no 1.12.2 counterpart, so it stays at the -1
                // sentinel. The nt columns read the notickvd NoTickSystem
                // through ChunkTicketManagerExtension (peripheral wiring
                // pass); they stay -1 when the notickvd module is disabled
                // and the extension was never applied to the player chunk map.
                int item = -1;
                int ntManaged = -1;
                long ntPending = -1;
                if (level.getPlayerChunkMap() instanceof dev.superchunk.notickvd.common.ChunkTicketManagerExtension ext) {
                    ntManaged = ext.c2me$getManagedChunksCount();
                    ntPending = ext.c2me$getPendingLoadsCount();
                }
                sb.append(' ').append(level.provider.getDimensionType().getName())
                        .append("[item=").append(item)
                        .append(" loaded=").append(loaded)
                        .append(" ntManaged=").append(ntManaged)
                        .append(" ntPending=").append(ntPending)
                        .append(']');
            }
            LOGGER.info("[chunk-census] mspt={} heap={}MB/{}MB{}",
                    String.format("%.1f", mspt), usedMB, maxMB, sb);
        } catch (Throwable ignored) {
        }
    }
}
