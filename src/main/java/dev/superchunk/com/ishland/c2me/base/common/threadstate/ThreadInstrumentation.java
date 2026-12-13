package dev.superchunk.com.ishland.c2me.base.common.threadstate;

/**
 * Transcribed from upstream C2ME (bundled in SuperChunk) src/main/java/dev/superchunk/com/ishland/c2me/base/common/threadstate/ThreadInstrumentation.java (q-superchunk-port-0248, 2026-12-13). Unverified transcription: not compile-checked or runtime-tested yet.
 *
 * <p>1.12.2 adaptations: Guava {@code ThreadFactoryBuilder} replaced with a
 * plain daemon {@code ThreadFactory} (no Guava dependency on the 1122 side);
 * {@code Thread.threadId()} (Java 19+) degraded to {@code Thread.getId()};
 * {@code String.indent(4)} (Java 12+) degraded to a local indent helper.
 */
import java.lang.management.ThreadInfo;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

public class ThreadInstrumentation {

    private static final ScheduledExecutorService CLEANER = Executors.newSingleThreadScheduledExecutor(
            new ThreadFactory() {
                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "ThreadStateHolderCleaner");
                    t.setDaemon(true);
                    return t;
                }
            }
    );

    private static final ConcurrentHashMap<Thread, ThreadState> threadStateMap = new ConcurrentHashMap<Thread, ThreadState>();

    private static final ThreadLocal<ThreadState> threadStateThreadLocal = ThreadLocal.withInitial(new Supplier<ThreadState>() {
        @Override
        public ThreadState get() {
            return getOrCreate(Thread.currentThread());
        }
    });

    static {
        CLEANER.scheduleAtFixedRate(
                new Runnable() {
                    @Override
                    public void run() {
                        threadStateMap.entrySet().removeIf(entry -> !entry.getKey().isAlive());
                    }
                },
                30,
                30,
                TimeUnit.SECONDS
        );
    }

    public static ThreadState getOrCreate(Thread thread) {
        return threadStateMap.computeIfAbsent(thread, unused -> new ThreadState());
    }

    public static ThreadState get(Thread thread) {
        return threadStateMap.get(thread);
    }

    public static ThreadState getCurrent() {
        return threadStateThreadLocal.get();
    }

    public static String printState(ThreadInfo threadInfo) {
        return printState(threadInfo.getThreadName(), threadInfo.getThreadId(), findFromTid(threadInfo.getThreadId()));
    }

    public static Set<Map.Entry<Thread, ThreadState>> entrySet() {
        return Collections.unmodifiableSet(threadStateMap.entrySet());
    }

    public static String printState(String name, long tid, ThreadState state) {
        if (state != null) {
            RunningWork[] runningWorks = state.toArray();
            if (runningWorks.length != 0) {
                StringBuilder builder = new StringBuilder();
                builder.append("Task trace for thread \"").append(name).append("\" Id=").append(tid).append(" (obtained on a best-effort basis)\n");
                for (RunningWork runningWork : runningWorks) {
                    builder.append(indent(runningWork.toString(), 4));
                }
                return builder.toString();
            }
        }
        return null;
    }

    private static ThreadState findFromTid(long tid) {
        for (Map.Entry<Thread, ThreadState> entry : threadStateMap.entrySet()) {
            if (entry.getKey().getId() == tid) {
                return entry.getValue();
            }
        }
        return null;
    }

    /** Degraded replacement for {@code String.indent(int)}: prefixes every line, trailing newline kept per line. */
    private static String indent(String s, int width) {
        StringBuilder prefix = new StringBuilder();
        for (int i = 0; i < width; i++) {
            prefix.append(' ');
        }
        StringBuilder out = new StringBuilder();
        for (String line : s.split("\n", -1)) {
            if (line.length() == 0) {
                continue;
            }
            out.append(prefix).append(line).append('\n');
        }
        return out.toString();
    }

}
