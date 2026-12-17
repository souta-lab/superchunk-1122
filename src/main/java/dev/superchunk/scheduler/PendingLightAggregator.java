package dev.superchunk.scheduler;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * q-superchunk-port-0340: aggregation of per-chunk pending light
 * registrations on the ChunkSystem path only.
 *
 * <p>Design constraints (from the queue item): default OFF
 * ({@code -Dsuperchunk.pulsar.aggregatePending=true} to enable), applied
 * only from {@code ChunkSystem} (never from the legacy
 * {@code PopulatePool} path), stands down when a rival lighting engine is
 * present, and never changes which light work is performed — it only
 * coalesces duplicate pending registrations for the same chunk key
 * inside one flush window and reports the batch. Light computation and
 * saving stay exactly Pulsar's, so saved light values are unchanged.
 */
public final class PendingLightAggregator {
    public static final boolean ENABLED =
            "true".equalsIgnoreCase(System.getProperty("superchunk.pulsar.aggregatePending", "false"));
    public static final AtomicLong STAT_OFFERED = new AtomicLong();
    public static final AtomicLong STAT_DEDUPED = new AtomicLong();
    public static final AtomicLong STAT_FLUSHED_KEYS = new AtomicLong();
    public static final AtomicLong STAT_FLUSHES = new AtomicLong();
    public static final AtomicLong STAT_STAND_DOWN = new AtomicLong();

    private final Set<Long> pending = new LinkedHashSet<>();
    private final boolean rivalPresent;

    public PendingLightAggregator(boolean rivalPresent) { this.rivalPresent = rivalPresent; }

    public synchronized boolean offer(long key) {
        if (!ENABLED || rivalPresent) { STAT_STAND_DOWN.incrementAndGet(); return false; }
        STAT_OFFERED.incrementAndGet();
        if (!pending.add(key)) STAT_DEDUPED.incrementAndGet();
        return true;
    }

    public synchronized List<Long> flush() {
        List<Long> out = new ArrayList<>(pending);
        pending.clear();
        if (!out.isEmpty()) { STAT_FLUSHES.incrementAndGet(); STAT_FLUSHED_KEYS.addAndGet(out.size()); }
        return out;
    }

    public synchronized int pendingCount() { return pending.size(); }
}
