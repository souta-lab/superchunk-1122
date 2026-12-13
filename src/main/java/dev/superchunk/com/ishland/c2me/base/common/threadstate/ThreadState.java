package dev.superchunk.com.ishland.c2me.base.common.threadstate;

/**
 * Transcribed from upstream C2ME (bundled in SuperChunk) src/main/java/dev/superchunk/com/ishland/c2me/base/common/threadstate/ThreadState.java (q-superchunk-port-0248, 2026-12-13). Unverified transcription: not compile-checked or runtime-tested yet.
 *
 * <p>1.12.2 adaptation: upstream {@code WorkClosable} record expanded to a
 * plain final class (record-style accessors {@code state()}/{@code work()}
 * kept); {@code runningWorks.toArray(RunningWork[]::new)} (Java 11+)
 * degraded to {@code toArray(new RunningWork[0])}.
 */
import java.io.Closeable;
import java.util.ArrayDeque;
import java.util.concurrent.locks.ReentrantReadWriteLock;

public class ThreadState {

    private final ArrayDeque<RunningWork> runningWorks = new ArrayDeque<RunningWork>();
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    public void push(RunningWork runningWork) {
        lock.writeLock().lock();
        try {
            runningWorks.push(runningWork);
        } finally {
            lock.writeLock().unlock();
        }
    }

    public void pop(RunningWork runningWork) {
        lock.writeLock().lock();
        try {
            RunningWork popped = runningWorks.peek();
            if (popped != runningWork) {
                IllegalArgumentException exception = new IllegalArgumentException("Corrupt ThreadState");
                exception.printStackTrace();
                throw exception;
            }
            runningWorks.pop();
        } finally {
            lock.writeLock().unlock();
        }
    }

    public WorkClosable begin(RunningWork runningWork) {
        lock.writeLock().lock();
        try {
            runningWorks.push(runningWork);
            return new WorkClosable(this, runningWork);
        } finally {
            lock.writeLock().unlock();
        }
    }

    public RunningWork[] toArray() {
        lock.readLock().lock();
        try {
            return runningWorks.toArray(new RunningWork[0]);
        } finally {
            lock.readLock().unlock();
        }
    }

    /** Expanded from upstream record {@code WorkClosable(ThreadState, RunningWork)}. */
    public static final class WorkClosable implements Closeable {
        private final ThreadState state;
        private final RunningWork work;

        public WorkClosable(ThreadState state, RunningWork work) {
            this.state = state;
            this.work = work;
        }

        public ThreadState state() {
            return state;
        }

        public RunningWork work() {
            return work;
        }

        @Override
        public void close() {
            state.pop(work);
        }
    }

}
