/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/common/CheckedThreadLocalRandom.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.worldgen.threading;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ConcurrentModificationException;
import java.util.Objects;
import java.util.Random;
import java.util.function.Supplier;

/**
 * 1.12.2 adaptation of upstream CheckedThreadLocalRandom (which extends 1.21
 * LegacyRandomSource): 1.12.2 has no RandomSource abstraction, so this extends
 * java.util.Random directly with the same owner-thread check + per-thread fallback
 * mechanism and the same setSeed/next(int) interception points. The upstream
 * SMAP stack-trace enhancement and its pluggable Config flag have no 1.12.2
 * counterpart here and are replaced by the plain {@link #ENFORCE} switch.
 */
public class CheckedThreadLocalRandom extends Random {

    private static final Logger LOGGER = LogManager.getLogger("CheckedThreadLocalRandom");

    /** Upstream: Config.enforceSafeWorldRandomAccess. */
    public static volatile boolean ENFORCE = true;

    // Fallback instances are CheckedThreadLocalRandom with a null owner so the
    // protected Random.next(int) stays callable through the subclass type
    // (q-0257: calling next(int) on a plain Random reference does not compile).
    private static final ThreadLocal<CheckedThreadLocalRandom> FALLBACK =
            ThreadLocal.withInitial(() -> new CheckedThreadLocalRandom(new Random().nextLong(), () -> null));

    static {
        if (ENFORCE) {
            LOGGER.info("Enforcing safe world random access");
        } else {
            LOGGER.warn("Not enforcing safe world random access");
        }
    }

    private final Supplier<Thread> owner;

    public CheckedThreadLocalRandom(long seed, Supplier<Thread> owner) {
        super(seed);
        this.owner = Objects.requireNonNull(owner);
    }

    private boolean superchunk$isSafe() {
        Thread owner = this.owner != null ? this.owner.get() : null;
        boolean notOwner = owner != null && Thread.currentThread() != owner;
        if (notOwner) {
            superchunk$handleNotOwner();
            return false;
        } else {
            return true;
        }
    }

    private void superchunk$handleNotOwner() {
        StringBuilder builder = new StringBuilder();
        final String exceptionMessage = "ThreadLocalRandom accessed from a different thread (owner: "
                + this.owner.get().getName() + ", current: " + Thread.currentThread().getName() + ")";
        builder.append(exceptionMessage).append('\n');
        builder.append("This is usually NOT a bug in SuperChunk (C2ME threading issues), but a bug in another mod or in vanilla code. \n");
        builder.append("Possible solutions: \n");
        builder.append("  - Find possible causes in the stack trace below and \n");
        builder.append("    - if caused by another mod, report this to the corresponding mod authors \n");
        builder.append("    - if no other mods are involved, report this to SuperChunk \n");
        ConcurrentModificationException exception = new ConcurrentModificationException(exceptionMessage);

        final String s = builder.toString();
        LOGGER.error(s, exception);
        if (ENFORCE) {
            throw new RuntimeException(s + " \n (You may make this a fatal warning instead of a hard crash with the CheckedThreadLocalRandom.ENFORCE setting)", exception) {
                @Override
                public synchronized Throwable fillInStackTrace() {
                    return this;
                }
            };
        }
    }

    @Override
    public void setSeed(long seed) {
        if (superchunk$isSafe()) {
            super.setSeed(seed);
        } else {
            FALLBACK.get().setSeed(seed);
        }
    }

    @Override
    protected int next(int bits) {
        if (superchunk$isSafe()) {
            return super.next(bits);
        } else {
            return FALLBACK.get().next(bits);
        }
    }
}
