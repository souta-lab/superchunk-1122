package dev.superchunk;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.WorldServer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.concurrent.ConcurrentHashMap;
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
 *   <li>{@code ringsummary calls= total= known= cached= inFlight= fresh= negative=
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

    // ---- K2 capture instrumentation (q-superchunk-port-0513, design
    // qp-sc0510-1032 section 4). Always-on counters; per-event lines only
    // under ENABLED and rate-capped, because loadEntities sits on the
    // chunk-load path. Counters are the evidence; lines are the locator.
    /** WorldServer.loadEntities invoked off the server thread. */
    public static final AtomicLong K2_LOADENT_OFFTHREAD = new AtomicLong();
    /**
     * Positive-control counter (q-superchunk-port-0553): every
     * WorldServer.loadEntities invocation, any thread, including the
     * Layer 2 drain re-entry. Before this counter existed, "loadEntities
     * was exercised at all during a leg" could only be inferred
     * indirectly from dupRemoveTotal &gt; 0; now a leg can show
     * {@code loadEntTotal > 0} with {@code loadEntOffThread == 0}
     * directly from the summary line.
     */
    public static final AtomicLong K2_LOADENT_TOTAL = new AtomicLong();
    /** loadEntities invocations that arrived on the server thread. */
    public static final AtomicLong K2_LOADENT_ONTHREAD = new AtomicLong();
    // onLoad route counters (q-superchunk-port-0553): Chunk.onLoad is the
    // only caller of loadEntities, so counting its executions per call
    // route is the second half of the positive control. Sites:
    public static final int ONLOAD_REGISTER = 0;
    public static final int ONLOAD_DORMANT = 1;
    public static final int ONLOAD_SITEC = 2;
    public static final int ONLOAD_FALLBACK = 3;
    private static final String[] ONLOAD_SITE_KEYS =
            {"onLoadRegister", "onLoadDormant", "onLoadSiteC", "onLoadFallback"};
    private static final AtomicLongArray K2_ONLOAD_TOTAL = new AtomicLongArray(4);
    private static final AtomicLongArray K2_ONLOAD_OFFTHREAD = new AtomicLongArray(4);
    /** World.removeEntityDangerously invocations, any thread. */
    public static final AtomicLong K2_DUPREMOVE_TOTAL = new AtomicLong();
    /** removeEntityDangerously invoked off the server thread. */
    public static final AtomicLong K2_DUPREMOVE_OFFTHREAD = new AtomicLong();
    /** removeEntityDangerously off-thread with loadEntities/canAddEntity on the stack. */
    public static final AtomicLong K2_DUPREMOVE_VIA_LOADENT_OFFTHREAD = new AtomicLong();
    private static final AtomicLong K2_LOADENT_LINES = new AtomicLong();
    private static final AtomicLong K2_DUPREMOVE_LINES = new AtomicLong();
    private static final long K2_LINE_CAP = 64L;
    private static final java.util.concurrent.atomic.AtomicBoolean K2_CONFIG_LOGGED =
            new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * Probe 3 (design section 4), unconditional form (q-superchunk-port-0521):
     * emit the {@code k2cap config} context line once per JVM, independent of
     * any probe hit. Called at world load (from {@code SuperChunkMod}) and
     * still reachable from the first off-thread loadEntities hit, so a leg
     * with zero K2 events still records the exact configuration the counters
     * were measured under. Gated by ENABLED like the other k2cap lines.
     */
    public static void logK2Config() {
        if (!ENABLED) {
            return;
        }
        if (K2_CONFIG_LOGGED.compareAndSet(false, true)) {
            LOGGER.info("k2cap config chunkSystem={} prefetch={} deferLoads={}",
                    SuperChunkMod.config().chunkSystemEnabled(),
                    SuperChunkMod.config().prefetchEnabled(),
                    SuperChunkMod.config().deferEntityLoads());
        }
    }

    /** Server-thread test shared by the K2 probes (null server counts as on-thread). */
    public static boolean onServerThread(WorldServer world) {
        MinecraftServer srv = world == null ? null : world.getMinecraftServer();
        return srv == null || srv.isCallingFromMinecraftThread();
    }

    /**
     * Positive control (q-superchunk-port-0553): count every
     * {@code WorldServer.loadEntities} invocation, before any defer or
     * thread decision. Called from the HEAD inject of
     * {@code EntityLoadDeferMixin} on every entry, including the Layer 2
     * drain re-entry (which arrives on the server thread).
     */
    public static void recordK2LoadEntitiesCall(boolean onServerThread) {
        K2_LOADENT_TOTAL.incrementAndGet();
        if (onServerThread) {
            K2_LOADENT_ONTHREAD.incrementAndGet();
        }
    }

    /**
     * Positive control (q-superchunk-port-0553): count one
     * {@code Chunk.onLoad()} execution by call route. Deferred
     * activations drained by {@code PendingChunkActivations} are counted
     * at drain time under their origin route (dormant / siteC), so the
     * four route totals together cover every onLoad execution the
     * SuperChunk call sites perform.
     */
    public static void recordK2OnLoad(int site, boolean onServerThread) {
        K2_ONLOAD_TOTAL.incrementAndGet(site);
        if (!onServerThread) {
            K2_ONLOAD_OFFTHREAD.incrementAndGet(site);
        }
    }

    /** Total onLoad executions recorded for one route (test/summary accessor). */
    public static long onLoadTotal(int site) {
        return K2_ONLOAD_TOTAL.get(site);
    }

    /** Off-thread onLoad executions recorded for one route (test/summary accessor). */
    public static long onLoadOffThread(int site) {
        return K2_ONLOAD_OFFTHREAD.get(site);
    }

    /**
     * All K2 counters as one strict {@code key=value} line
     * (q-superchunk-port-0521; positive-control counters added by
     * q-superchunk-port-0553). {@code K2_DUPREMOVE_TOTAL} includes
     * server-thread removals and cannot be reconstructed from the capped
     * per-event lines, so this summary is the only exact source for it.
     * The {@code loadEntTotal}/{@code onLoad*} keys let a leg prove the
     * instruments were exercised (totals &gt; 0) while the off-thread
     * counters stayed at zero.
     */
    public static String k2capSummary() {
        StringBuilder line = new StringBuilder()
                .append("k2capsummary loadEntOffThread=").append(K2_LOADENT_OFFTHREAD.get())
                .append(" dupRemoveTotal=").append(K2_DUPREMOVE_TOTAL.get())
                .append(" dupRemoveOffThread=").append(K2_DUPREMOVE_OFFTHREAD.get())
                .append(" dupRemoveViaLoadEntOffThread=").append(K2_DUPREMOVE_VIA_LOADENT_OFFTHREAD.get())
                .append(" loadEntTotal=").append(K2_LOADENT_TOTAL.get())
                .append(" loadEntOnThread=").append(K2_LOADENT_ONTHREAD.get());
        for (int site = 0; site < ONLOAD_SITE_KEYS.length; site++) {
            line.append(' ').append(ONLOAD_SITE_KEYS[site]).append('=').append(K2_ONLOAD_TOTAL.get(site))
                    .append(' ').append(ONLOAD_SITE_KEYS[site]).append("Off=").append(K2_ONLOAD_OFFTHREAD.get(site));
        }
        return line.toString();
    }

    /** Log {@link #k2capSummary()} (diag-gated); returns the line either way. */
    public static String logK2Summary() {
        String line = k2capSummary();
        if (ENABLED) {
            LOGGER.info(line);
        }
        return line;
    }

    /**
     * Log the {@code /sc} chunksystem state line (diag-gated); returns the
     * line either way (q-superchunk-port-0540). Before this, the line built
     * by {@code ScCommand.describeChunkSystem()} — the only source of the
     * populate deferral counters {@code deferrals=} (STAT_POPULATE_NESTED_
     * DEFERRALS), {@code deferPending=} and {@code deferRecovered=} — was
     * returned to the command sender only and never reached the server log,
     * so the q-0527 re-run 3 leg (sc-legfire-0537) could not recover the
     * mandatory deferral collation from any log file. Logging it here,
     * under the same logger as {@code k2capsummary}, makes the collation
     * grep-recoverable from the server log.
     */
    public static String logChunkSystemLine(String line) {
        if (ENABLED) {
            LOGGER.info(line);
        }
        return line;
    }

    /** Probe 1 (design section 4): off-thread loadEntities, with caller stack. */
    public static void recordK2LoadEntitiesOffThread(int entityCount) {
        K2_LOADENT_OFFTHREAD.incrementAndGet();
        if (ENABLED && K2_LOADENT_LINES.incrementAndGet() <= K2_LINE_CAP) {
            LOGGER.info("k2cap loadEntities thread={} server=false n={} stack={}",
                    Thread.currentThread().getName(), entityCount, k2Stack(12));
        }
    }

    /** Probe 2 (design section 4): removeEntityDangerously, stack-classified. */
    public static void recordK2RemoveEntityDangerously(boolean offThread, java.util.UUID uuid) {
        K2_DUPREMOVE_TOTAL.incrementAndGet();
        if (!offThread) {
            return;
        }
        K2_DUPREMOVE_OFFTHREAD.incrementAndGet();
        boolean viaLoadEntities = false;
        boolean viaOnLoad = false;
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
            String cls = frame.getClassName();
            String method = frame.getMethodName();
            if (cls.endsWith("WorldServer") && (method.equals("loadEntities") || method.equals("canAddEntity"))) {
                viaLoadEntities = true;
            }
            if (cls.endsWith("world.chunk.Chunk") || cls.endsWith(".Chunk")) {
                if (method.equals("onLoad")) {
                    viaOnLoad = true;
                }
            }
        }
        if (viaLoadEntities) {
            K2_DUPREMOVE_VIA_LOADENT_OFFTHREAD.incrementAndGet();
        }
        if (ENABLED && K2_DUPREMOVE_LINES.incrementAndGet() <= K2_LINE_CAP) {
            LOGGER.info("k2cap dupRemove thread={} uuid={} viaLoadEntities={} viaOnLoad={} stack={}",
                    Thread.currentThread().getName(), uuid, viaLoadEntities, viaOnLoad, k2Stack(16));
        }
    }

    private static String k2Stack(int maxFrames) {
        StackTraceElement[] trace = Thread.currentThread().getStackTrace();
        StringBuilder out = new StringBuilder();
        int emitted = 0;
        for (StackTraceElement frame : trace) {
            String cls = frame.getClassName();
            if (cls.startsWith("java.lang.Thread") || cls.startsWith("dev.superchunk.SuperChunkDiag")) {
                continue;
            }
            if (emitted > 0) {
                out.append(" <- ");
            }
            out.append(cls).append('#').append(frame.getMethodName());
            if (++emitted >= maxFrames) {
                break;
            }
        }
        return out.toString();
    }

    // Ring / provide aggregates (unbounded call rate -> counters, not lines).
    private static final AtomicLong RING_CALLS = new AtomicLong();
    private static final AtomicLong RING_TOTAL = new AtomicLong();
    private static final AtomicLong RING_KNOWN = new AtomicLong();
    private static final AtomicLong RING_CACHED = new AtomicLong();
    private static final AtomicLong RING_INFLIGHT = new AtomicLong();
    private static final AtomicLong RING_FRESH = new AtomicLong();
    private static final AtomicLong RING_NEGATIVE = new AtomicLong();
    private static final AtomicLong RING_SKIPPED = new AtomicLong();
    private static final AtomicLongArray FRESH_HIST = new AtomicLongArray(65);
    private static final AtomicLong PROVIDE_CALLS = new AtomicLong();
    private static final AtomicLong PROVIDE_WAIT_SUM_US = new AtomicLong();
    private static final AtomicLong PROVIDE_HOLD_SUM_US = new AtomicLong();
    private static final AtomicLong PROVIDE_WAIT_MAX_US = new AtomicLong();
    private static final AtomicLong PROVIDE_HOLD_MAX_US = new AtomicLong();
    private static final long SUMMARY_EVERY = 8192L;

    private SuperChunkDiag() {
    }

    public static void recordRing(int total, int known, int cached, int inFlight, int fresh, int negative) {
        // provideChunk fires ~10^8 times per gen run (q-0073 leg): when diag
        // is off this must be a single boolean check, not atomic increments.
        if (!ENABLED) return;
        RING_TOTAL.addAndGet(total);
        RING_KNOWN.addAndGet(known);
        RING_CACHED.addAndGet(cached);
        RING_INFLIGHT.addAndGet(inFlight);
        RING_FRESH.addAndGet(fresh);
        RING_NEGATIVE.addAndGet(negative);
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
            LOGGER.info("ringsummary calls={} total={} known={} cached={} inFlight={} fresh={} negative={} hist={}",
                    calls, RING_TOTAL.get(), RING_KNOWN.get(), RING_CACHED.get(),
                    RING_INFLIGHT.get(), RING_FRESH.get(), RING_NEGATIVE.get(), hist);
        }
    }

    /** Ring scan suppressed by the centre memo (q-0102); not a ring call. */
    public static void recordRingSkipped() {
        if (!ENABLED) return;
        RING_SKIPPED.incrementAndGet();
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

    // ---- Lead-time instrument (q-superchunk-port-0083, diag only) ----
    // Per discovered position: discovery offset (distSq), enqueue, flush
    // (+trigger) and demand timestamps, reduced to histograms so no
    // per-event lines are emitted. Outcomes: 0 cache-hit, 1 urgent-single,
    // 2 urgent-batch, 3 poll-miss (in-flight at demand), 4 undiscovered
    // vanilla (no entry), 5 waste-evict (generated, evicted undemanded).
    // Time buckets (ms): 0-100,100-300,300-600,600-1200,1200-1800,
    // 1800-2400,2400-3000,3000+. Lead = demand-enqueue; dwell = flush-
    // enqueue by trigger (0 threshold,1 dwell,2 urgent-single,3 urgent);
    // margin = demand-flush (cache-hit only). Offset lead by distSq 0/1/2+.
    private static final long[] LEAD_BUCKET_MS = {100, 300, 600, 1200, 1800, 2400, 3000};
    static int leadBucket(long ms) {
        for (int i = 0; i < LEAD_BUCKET_MS.length; i++) {
            if (ms < LEAD_BUCKET_MS[i]) return i;
        }
        return LEAD_BUCKET_MS.length;
    }
    private static final class LeadEntry {
        final int distSq;
        volatile long enqueuedNanos;
        volatile long flushedNanos;
        LeadEntry(int distSq) { this.distSq = distSq; }
    }
    private static final ConcurrentHashMap<Long, LeadEntry> LEAD = new ConcurrentHashMap<>();
    private static final AtomicLongArray LEAD_HIST = new AtomicLongArray(6 * 8);
    private static final AtomicLongArray DWELL_HIST = new AtomicLongArray(4 * 8);
    private static final AtomicLongArray MARGIN_HIST = new AtomicLongArray(8);
    private static final AtomicLongArray OFFSET_LEAD_HIST = new AtomicLongArray(3 * 8);
    private static final AtomicLongArray PENDING_AT_URGENT = new AtomicLongArray(18);
    private static final AtomicLongArray OLDEST_AGE_AT_URGENT = new AtomicLongArray(8);
    private static final AtomicLong LEAD_ENQUEUED = new AtomicLong();
    private static final AtomicLong LEAD_CAP_DROPPED = new AtomicLong();
    private static final AtomicLong LEAD_DEMANDS = new AtomicLong();
    private static final AtomicLong LEAD_FLUSHES = new AtomicLong();

    public static void leadDiscovered(long key, int distSq) {
        if (!ENABLED) return;
        LEAD.putIfAbsent(key, new LeadEntry(distSq));
    }
    public static void leadEnqueued(long key) {
        if (!ENABLED) return;
        LeadEntry e = LEAD.get(key);
        if (e != null && e.enqueuedNanos == 0) {
            e.enqueuedNanos = System.nanoTime();
            LEAD_ENQUEUED.incrementAndGet();
        }
    }
    public static void leadCapDropped() {
        if (ENABLED) LEAD_CAP_DROPPED.incrementAndGet();
    }
    public static void leadFlushed(long key, int trigger) {
        if (!ENABLED) return;
        LeadEntry e = LEAD.get(key);
        if (e == null) return;
        long now = System.nanoTime();
        e.flushedNanos = now;
        if (e.enqueuedNanos != 0) {
            DWELL_HIST.incrementAndGet(trigger * 8 + leadBucket((now - e.enqueuedNanos) / 1_000_000L));
        }
        if (LEAD_FLUSHES.incrementAndGet() % 256 == 0) leadSummary();
    }
    /** pendingSize/oldestAgeMs only meaningful for urgent outcomes (1,2). */
    public static void leadForget(long key) {
        if (ENABLED) LEAD.remove(key);
    }
    public static void leadDemand(long key, int outcome, int pendingSize, long oldestAgeMs) {
        leadDemandAt(key, outcome, pendingSize, oldestAgeMs, System.nanoTime());
    }
    public static void leadDemandAt(long key, int outcome, int pendingSize, long oldestAgeMs,
                                    long now) {
        if (!ENABLED) return;
        LeadEntry e = LEAD.remove(key);
        if (e == null) {
            LEAD_HIST.incrementAndGet(4 * 8); // undiscovered: no lead measurable
        } else if (e.enqueuedNanos != 0) {
            int b = leadBucket((now - e.enqueuedNanos) / 1_000_000L);
            LEAD_HIST.incrementAndGet(outcome * 8 + b);
            OFFSET_LEAD_HIST.incrementAndGet(Math.min(e.distSq, 2) * 8 + b);
            if (outcome == 0 && e.flushedNanos != 0) {
                MARGIN_HIST.incrementAndGet(leadBucket((now - e.flushedNanos) / 1_000_000L));
            }
        } else {
            LEAD_HIST.incrementAndGet(outcome * 8); // discovered, never enqueued (cap)
        }
        if (outcome == 1 || outcome == 2) {
            PENDING_AT_URGENT.incrementAndGet(Math.min(Math.max(pendingSize, 0), 17));
            OLDEST_AGE_AT_URGENT.incrementAndGet(leadBucket(Math.max(oldestAgeMs, 0)));
        }
        if (LEAD_DEMANDS.incrementAndGet() % 16 == 0) leadSummary();
    }
    public static void leadEvicted(long key) {
        if (!ENABLED) return;
        LeadEntry e = LEAD.remove(key);
        if (e != null && e.enqueuedNanos != 0) {
            LEAD_HIST.incrementAndGet(5 * 8
                    + leadBucket((System.nanoTime() - e.enqueuedNanos) / 1_000_000L));
        }
    }
    private static String hist(AtomicLongArray a, int off, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            if (i > 0) sb.append(',');
            sb.append(a.get(off + i));
        }
        return sb.toString();
    }
    public static void leadSummary() {
        if (!ENABLED) return;
        LOGGER.info("leadsummary enqueued={} capDropped={} demands={} flushes={} resident={}"
                        + " leadHit={} leadUrgentSingle={} leadUrgentBatch={} leadPollMiss={}"
                        + " leadUndiscovered={} wasteEvict={} dwellThreshold={} dwellDwell={}"
                        + " dwellUrgentSingle={} dwellUrgent={} marginHit={}"
                        + " offsetLead0={} offsetLead1={} offsetLead2={}"
                        + " pendingAtUrgent={} oldestAgeAtUrgent={}"
                        + " ringCalls={} ringTotal={} ringSkipped={}",
                LEAD_ENQUEUED.get(), LEAD_CAP_DROPPED.get(), LEAD_DEMANDS.get(),
                LEAD_FLUSHES.get(), LEAD.size(),
                hist(LEAD_HIST, 0, 8), hist(LEAD_HIST, 8, 8), hist(LEAD_HIST, 16, 8),
                hist(LEAD_HIST, 24, 8), hist(LEAD_HIST, 32, 8), hist(LEAD_HIST, 40, 8),
                hist(DWELL_HIST, 0, 8), hist(DWELL_HIST, 8, 8), hist(DWELL_HIST, 16, 8),
                hist(DWELL_HIST, 24, 8), hist(MARGIN_HIST, 0, 8),
                hist(OFFSET_LEAD_HIST, 0, 8), hist(OFFSET_LEAD_HIST, 8, 8),
                hist(OFFSET_LEAD_HIST, 16, 8),
                hist(PENDING_AT_URGENT, 0, 18), hist(OLDEST_AGE_AT_URGENT, 0, 8),
                RING_CALLS.get(), RING_TOTAL.get(), RING_SKIPPED.get());
    }

    public static long usSince(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000L;
    }
}
