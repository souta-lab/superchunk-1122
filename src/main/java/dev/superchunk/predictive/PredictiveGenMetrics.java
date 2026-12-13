package dev.superchunk.predictive;

import dev.superchunk.config.PredictiveGen;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.ref.WeakReference;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * SuperChunk {@code dist.predictiveGen} proof metrics — one {@code [predictive-gen]} log line
 * per second while there is predictor activity. Transcribed from upstream
 * {@code dev.superchunk.predictive.PredictiveGenMetrics} (slf4j replaced by log4j2, this
 * tree's logger; counters/gauges/gating unchanged).
 *
 * <p>Counters: issued/retracted tickets; hits/misses (a predicted chunk is a HIT when it
 * enters the predicting player's real view within the hit window, else a MISS on expiry).
 * Gauges (volatile snapshots per world, summed across registered loaders): active corridor
 * players, desired/ticketed chunks, in-flight predicted loads.
 */
public final class PredictiveGenMetrics {

    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-PredictiveGen");

    private static final AtomicBoolean STARTED = new AtomicBoolean(false);

    static final AtomicLong TICKETS_ISSUED = new AtomicLong();
    static final AtomicLong TICKETS_RETRACTED = new AtomicLong();
    static final AtomicLong HITS = new AtomicLong();
    static final AtomicLong MISSES = new AtomicLong();
    /** Hit samples dropped because the pending-hit table hit its bound (untracked). */
    static final AtomicLong HIT_SAMPLES_DROPPED = new AtomicLong();

    /**
     * Per-world loaders held by WeakReference so a world torn down without close() can still
     * be collected. Cleared entries are pruned on the next tick.
     */
    private static final CopyOnWriteArrayList<WeakReference<PredictiveChunkLoader>> LOADERS = new CopyOnWriteArrayList<>();

    private PredictiveGenMetrics() {
    }

    static void register(PredictiveChunkLoader loader) {
        for (WeakReference<PredictiveChunkLoader> ref : LOADERS) {
            if (ref.get() == loader) {
                return;
            }
        }
        LOADERS.add(new WeakReference<>(loader));
    }

    static void unregister(PredictiveChunkLoader loader) {
        LOADERS.removeIf(ref -> {
            PredictiveChunkLoader l = ref.get();
            return l == null || l == loader;
        });
    }

    /** Starts the 1s collector thread once; cheap checked no-op afterwards (and when logging is OFF). */
    static void ensureStarted() {
        if (!PredictiveGen.LOG_METRICS) return;
        if (STARTED.get()) return;
        if (!STARTED.compareAndSet(false, true)) return;
        final Thread thread = new Thread(PredictiveGenMetrics::run, "superchunk-predictive-gen-metrics");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        thread.start();
    }

    private static void run() {
        long lastIssued = 0, lastRetracted = 0, lastHits = 0, lastMisses = 0, lastDropped = 0;
        while (true) {
            try {
                Thread.sleep(1000L);
            } catch (InterruptedException e) {
                return;
            }
            try {
                final long issued = TICKETS_ISSUED.get();
                final long retracted = TICKETS_RETRACTED.get();
                final long hits = HITS.get();
                final long misses = MISSES.get();
                final long dropped = HIT_SAMPLES_DROPPED.get();

                int players = 0, desired = 0, ticketed = 0, inFlight = 0, pendingHits = 0;
                for (WeakReference<PredictiveChunkLoader> ref : LOADERS) {
                    PredictiveChunkLoader loader = ref.get();
                    if (loader == null) {
                        LOADERS.remove(ref);
                        continue;
                    }
                    players += loader.gaugeActivePlayers;
                    desired += loader.gaugeDesiredChunks;
                    ticketed += loader.gaugeTicketedChunks;
                    inFlight += loader.gaugeInFlightLoads;
                    pendingHits += loader.gaugePendingHitSamples;
                }

                final long dIssued = issued - lastIssued;
                final long dRetracted = retracted - lastRetracted;
                final long dHits = hits - lastHits;
                final long dMisses = misses - lastMisses;
                final long dDropped = dropped - lastDropped;
                lastIssued = issued;
                lastRetracted = retracted;
                lastHits = hits;
                lastMisses = misses;
                lastDropped = dropped;

                if (players == 0 && desired == 0 && ticketed == 0 && inFlight == 0
                        && dIssued == 0 && dRetracted == 0 && dHits == 0 && dMisses == 0) {
                    continue;
                }

                final long resolved = hits + misses;
                final String hitRate = resolved == 0
                        ? "n/a"
                        : String.format(Locale.ROOT, "%.1f%%", 100.0 * hits / resolved);
                LOGGER.info("[predictive-gen] players={} desired={} ticketed={} inFlight={} pendingHitSamples={} "
                                + "issued=+{} retracted=+{} hits=+{} misses=+{} hitRate={} ({}/{} cumulative){}",
                        players, desired, ticketed, inFlight, pendingHits,
                        dIssued, dRetracted, dHits, dMisses, hitRate, hits, resolved,
                        dDropped > 0 ? " droppedHitSamples=+" + dDropped : "");
            } catch (Throwable t) {
                LOGGER.warn("[predictive-gen] metrics tick failed", t);
            }
        }
    }
}
