package dev.superchunk;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.concurrent.atomic.AtomicLong;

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
 *   <li>{@code ring radius= total= known= cached= inFlight= fresh= thread=}
 *       — one per prefetch call; the fresh= column is the fresh histogram.</li>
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

    private SuperChunkDiag() {
    }

    public static long usSince(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000L;
    }
}
