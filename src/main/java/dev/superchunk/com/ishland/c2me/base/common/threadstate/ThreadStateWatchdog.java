package dev.superchunk.com.ishland.c2me.base.common.threadstate;

/**
 * Transcribed from upstream C2ME (bundled in SuperChunk) src/main/java/dev/superchunk/com/ishland/c2me/base/common/threadstate/ThreadInstrumentation.java (q-superchunk-port-0248, 2026-12-13). Unverified transcription: not compile-checked or runtime-tested yet.
 *
 * <p>New on the 1.12.2 side (no upstream counterpart class): periodic
 * minimal form of the upstream reporting shape. Upstream reports are
 * event-driven only — {@code MixinDedicatedServerWatchdog} prepends
 * {@code ThreadInstrumentation.printState(threadInfo)} to a watchdog crash
 * report and dumps every {@code entrySet()} entry into it, and
 * {@code MixinMinecraftServer} (chunksystem) periodically prints
 * {@code printState(name, tid, state)} for all tracked threads while
 * shutdown waits. This class keeps that reporting shape (same
 * {@code printState(entry)} calls over {@code ThreadInstrumentation.entrySet()},
 * same defensive try/catch) but runs it on a fixed interval: threads whose
 * {@code ThreadMXBean} state stays {@code RUNNABLE} or {@code BLOCKED} for
 * at least the threshold are logged at WARN, with a per-state aggregate
 * summary at DEBUG. Only threads that entered a {@code ThreadState} via
 * {@code ThreadInstrumentation.getCurrent()}/{@code getOrCreate} are
 * tracked (upstream best-effort basis).
 *
 * <p>Knobs (system properties): {@code superchunk.threadstate.watchdog.enabled}
 * (default true), {@code .intervalSeconds} (default 30),
 * {@code .thresholdSeconds} (default 60).
 */
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ThreadStateWatchdog {

    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-ThreadStateWatchdog");

    public static final boolean ENABLED = !"false".equalsIgnoreCase(
            System.getProperty("superchunk.threadstate.watchdog.enabled", "true"));
    public static final long INTERVAL_SECONDS = parseLongProperty(
            "superchunk.threadstate.watchdog.intervalSeconds", 30L);
    public static final long THRESHOLD_SECONDS = parseLongProperty(
            "superchunk.threadstate.watchdog.thresholdSeconds", 60L);

    private static final AtomicBoolean STARTED = new AtomicBoolean(false);
    private static final ScheduledExecutorService EXECUTOR = Executors.newSingleThreadScheduledExecutor(
            new ThreadFactory() {
                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "ThreadStateWatchdog");
                    t.setDaemon(true);
                    return t;
                }
            });

    /** tid -> nanoTime when RUNNABLE/BLOCKED tracking began. */
    private static final ConcurrentHashMap<Long, Long> firstSeenNanos = new ConcurrentHashMap<Long, Long>();
    /** tid -> nanoTime of last WARN report (re-report at most once per threshold). */
    private static final ConcurrentHashMap<Long, Long> lastReportedNanos = new ConcurrentHashMap<Long, Long>();

    private ThreadStateWatchdog() {
    }

    /** Idempotent. Called once from {@code SuperChunkMod} preInit (upstream reporting mixins are unconditional). */
    public static void start() {
        if (!ENABLED) {
            LOGGER.info("ThreadState watchdog disabled (superchunk.threadstate.watchdog.enabled=false)");
            return;
        }
        if (!STARTED.compareAndSet(false, true)) {
            return;
        }
        EXECUTOR.scheduleAtFixedRate(new Runnable() {
            @Override
            public void run() {
                reportOnce();
            }
        }, INTERVAL_SECONDS, INTERVAL_SECONDS, TimeUnit.SECONDS);
        LOGGER.info("ThreadState watchdog started (interval={}s threshold={}s)", INTERVAL_SECONDS, THRESHOLD_SECONDS);
    }

    /** One aggregation/reporting pass over all tracked threads. Also called by the scheduler. */
    public static void reportOnce() {
        try {
            long now = System.nanoTime();
            long thresholdNanos = TimeUnit.SECONDS.toNanos(THRESHOLD_SECONDS);
            ThreadMXBean bean = ManagementFactory.getThreadMXBean();
            Map<Thread.State, Integer> counts = new EnumMap<Thread.State, Integer>(Thread.State.class);

            for (Map.Entry<Thread, ThreadState> entry : ThreadInstrumentation.entrySet()) {
                Thread thread = entry.getKey();
                long tid = thread.getId();
                if (!thread.isAlive()) {
                    firstSeenNanos.remove(tid);
                    lastReportedNanos.remove(tid);
                    continue;
                }
                ThreadInfo info = bean.getThreadInfo(tid);
                if (info == null) {
                    firstSeenNanos.remove(tid);
                    lastReportedNanos.remove(tid);
                    continue;
                }
                Thread.State state = info.getThreadState();
                counts.put(state, counts.containsKey(state) ? counts.get(state) + 1 : 1);

                if (state == Thread.State.RUNNABLE || state == Thread.State.BLOCKED) {
                    Long first = firstSeenNanos.putIfAbsent(tid, now);
                    long since = now - (first == null ? now : first.longValue());
                    if (since >= thresholdNanos) {
                        Long last = lastReportedNanos.get(tid);
                        if (last == null || now - last.longValue() >= thresholdNanos) {
                            lastReportedNanos.put(tid, now);
                            String trace = ThreadInstrumentation.printState(thread.getName(), tid, entry.getValue());
                            LOGGER.warn("Long-running {} thread \"{}\" Id={} for {} ms (lock={}){}",
                                    state, thread.getName(), tid,
                                    TimeUnit.NANOSECONDS.toMillis(since),
                                    info.getLockName(),
                                    trace == null ? "" : "\n" + trace);
                        }
                    }
                } else {
                    firstSeenNanos.remove(tid);
                    lastReportedNanos.remove(tid);
                }
            }
            LOGGER.debug("ThreadState aggregate (tracked threads): {}", counts);
        } catch (Throwable t) {
            LOGGER.error("Failed to run ThreadState watchdog pass", t);
        }
    }

    private static long parseLongProperty(String key, long fallback) {
        try {
            long v = Long.parseLong(System.getProperty(key, Long.toString(fallback)));
            return v > 0 ? v : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

}
