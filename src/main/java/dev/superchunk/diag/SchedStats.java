package dev.superchunk.diag;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.concurrent.atomic.LongAdder;

/**
 * Transcribed from upstream SuperChunk src/main/java/dev/superchunk/diag/SchedStats.java
 * (q-superchunk-port-0248, 2026-12-13). Call sites wired into the ported
 * FlowSched {@code StatusAdvancingScheduler} in q-superchunk-port-0279
 * (2026-12-13); the counter-to-event mapping is documented on that class.
 * The scheduler's only production consumer is the C2ME chunk system, so
 * the counts describe chunk-system scheduling volume.
 *
 * <p>Test tool: counts what the chunk scheduler does ({@code -Dsuperchunk.debug.schedStats=true}),
 * to see where its task volume comes from. One line every 10 seconds with the counts since the
 * last line; divide by the chunks generated in that time. Off: every call site is guarded by
 * {@code if (SchedStats.ENABLED)}.
 */
public final class SchedStats {

    public static final boolean ENABLED = Boolean.getBoolean("superchunk.debug.schedStats");

    public static final int ENQUEUE = 0, TICK = 1, TICK_BUSY = 2, TICK_IDLE = 3, TICK_ADVANCE = 4, TICK_DOWNGRADE = 5,
            TICKET_ADD_DEP = 6, TICKET_ADD_EXT = 7, TICKET_REMOVE = 8, MARK_DIRTY = 9, MARK_DIRTY_SCHEDULED = 10,
            DEP_ADD = 11, DEP_REMOVE = 12, CONTEXT = 13, TICK_STALE = 14, TICK_CLEANUP = 15, TICKET_SAME_TARGET = 16;
    private static final String[] NAMES = {"enqueue", "tick", "tickBusy", "tickIdle", "tickAdvance", "tickDowngrade",
            "ticketAddDep", "ticketAddExt", "ticketRemove", "markDirty", "markDirtyScheduled", "depAdd", "depRemove",
            "context", "tickStale", "tickCleanup", "ticketNoTick"};
    private static final LongAdder[] COUNTS = new LongAdder[NAMES.length];
    private static final long[] LAST = new long[NAMES.length];

    static {
        for (int i = 0; i < COUNTS.length; i++) {
            COUNTS[i] = new LongAdder();
        }
        if (ENABLED) {
            // 1.12.2: Log4j2 directly (the deployed runtime's logger style), same logger name.
            Logger logger = LogManager.getLogger("SuperChunk-SchedStats");
            Thread t = new Thread(() -> {
                while (true) {
                    try {
                        Thread.sleep(10_000L);
                    } catch (InterruptedException e) {
                        return;
                    }
                    StringBuilder sb = new StringBuilder("[sched-stats] 10s:");
                    for (int i = 0; i < COUNTS.length; i++) {
                        long now = COUNTS[i].sum();
                        sb.append(' ').append(NAMES[i]).append('=').append(now - LAST[i]);
                        LAST[i] = now;
                    }
                    logger.info(sb.toString());
                }
            }, "superchunk-sched-stats");
            t.setDaemon(true);
            t.start();
        }
    }

    private SchedStats() {
    }

    public static void count(int what) {
        COUNTS[what].increment();
    }
}
