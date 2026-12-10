package dev.superchunk;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Discrimination instruments for the flip-seat analysis
 * (q-superchunk-port-0073, following superchunk-flipseat72-1211).
 *
 * <p>All per-event lines are gated behind {@code -Dsuperchunk.diag=true} so
 * production runs pay only a static boolean check; counters are always on
 * (two atomic increments on cold paths) so a leg can also read totals from
 * the periodic summary lines. Lines are single-line {@code key=value} so a
 * leg log can be reduced with grep/awk without a parser:
 * <ul>
 *   <li>{@code ringsummary calls= total= known= cached= inFlight= fresh=
 *       hist=f0,f1,...} — cumulative aggregate every 8192 prefetch calls.
 *       Per-event ring/provide lines are NOT emitted: spawn preparation
 *       calls provideChunk millions of times and per-event logging floods
 *       gigabytes and distorts the measurement (q-0073 first leg attempt).</li>
 *   <li>{@code providesummary calls= waitSum_us= holdSum_us= waitMax_us=
 *       holdMax_us=} — same aggregation for provideChunk genLock.</li>
 *   <li>{@code k1bypass kind=immediate|window count=} — K=1 GPU bypass.</li>
 *   <li>{@code batchphases K= A_us= B_us= store_us=} — batch prefetch phases
 *       (A biome-grid capture, B generateBatch dispatch, store slices).</li>
 *   <li>{@code collector K= queueWait_us= B_us=} — micro-batch collector flush.</li>
 *   <li>{@code genlock site=batch|single|provide wait_us= hold_us= [C_us= n=]}
 *       — genLock wait/hold; C_us is the phase-C generateChunk walk.</li>
 * </ul>
 */
public final class SuperChunkDiag {

    public static final Logger LOGGER = LogManager.getLogger("SuperChunk-Diag");
    public static final boolean ENABLED = Boolean.getBoolean("superchunk.diag");

    /** K=1 bypasses taken immediately (genLock held, nobody can join). */
    public static final AtomicLong K1_BYPASS_IMMEDIATE = new AtomicLong();
    /** K=1 bypasses taken at accumulation-window expiry. */
    public static final AtomicLong K1_BYPASS_WINDOW = new AtomicLong();

    // Ring / provide aggregates (unbounded call rate -> counters, not lines).
    private static final AtomicLong RING_CALLS = new AtomicLong();
    private static final AtomicLong RING_TOTAL = new AtomicLong();
    private static final AtomicLong RING_KNOWN = new AtomicLong();
    private static final AtomicLong RING_CACHED = new AtomicLong();
    private static final AtomicLong RING_INFLIGHT = new AtomicLong();
    private static final AtomicLong RING_FRESH = new AtomicLong();
    private static final AtomicLongArray FRESH_HIST = new AtomicLongArray(65);
    private static final AtomicLong PROVIDE_CALLS = new AtomicLong();
    private static final AtomicLong PROVIDE_WAIT_SUM_US = new AtomicLong();
    private static final AtomicLong PROVIDE_HOLD_SUM_US = new AtomicLong();
    private static final AtomicLong PROVIDE_WAIT_MAX_US = new AtomicLong();
    private static final AtomicLong PROVIDE_HOLD_MAX_US = new AtomicLong();
    private static final long SUMMARY_EVERY = 8192L;

    private SuperChunkDiag() {
    }

    public static void recordRing(int total, int known, int cached, int inFlight, int fresh) {
        // provideChunk fires ~10^8 times per gen run (q-0073 leg): when diag
        // is off this must be a single boolean check, not atomic increments.
        if (!ENABLED) return;
        RING_TOTAL.addAndGet(total);
        RING_KNOWN.addAndGet(known);
        RING_CACHED.addAndGet(cached);
        RING_INFLIGHT.addAndGet(inFlight);
        RING_FRESH.addAndGet(fresh);
        FRESH_HIST.incrementAndGet(Math.min(Math.max(fresh, 0), 64));
        long calls = RING_CALLS.incrementAndGet();
        if (ENABLED && calls % SUMMARY_EVERY == 0) {
            StringBuilder hist = new StringBuilder();
            int max = 64;
            while (max > 0 && FRESH_HIST.get(max) == 0) max--;
            for (int i = 0; i <= max; i++) {
                if (i > 0) hist.append(',');
                hist.append(FRESH_HIST.get(i));
            }
            LOGGER.info("ringsummary calls={} total={} known={} cached={} inFlight={} fresh={} hist={}",
                    calls, RING_TOTAL.get(), RING_KNOWN.get(), RING_CACHED.get(),
                    RING_INFLIGHT.get(), RING_FRESH.get(), hist);
        }
    }

    public static void recordProvide(long waitUs, long holdUs) {
        if (!ENABLED) return;
        PROVIDE_WAIT_SUM_US.addAndGet(waitUs);
        PROVIDE_HOLD_SUM_US.addAndGet(holdUs);
        PROVIDE_WAIT_MAX_US.accumulateAndGet(waitUs, Math::max);
        PROVIDE_HOLD_MAX_US.accumulateAndGet(holdUs, Math::max);
        long calls = PROVIDE_CALLS.incrementAndGet();
        if (ENABLED && calls % SUMMARY_EVERY == 0) {
            LOGGER.info("providesummary calls={} waitSum_us={} holdSum_us={} waitMax_us={} holdMax_us={}",
                    calls, PROVIDE_WAIT_SUM_US.get(), PROVIDE_HOLD_SUM_US.get(),
                    PROVIDE_WAIT_MAX_US.get(), PROVIDE_HOLD_MAX_US.get());
        }
    }

    public static long usSince(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000L;
    }
}
