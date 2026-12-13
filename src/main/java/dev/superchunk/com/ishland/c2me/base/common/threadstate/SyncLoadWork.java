package dev.superchunk.com.ishland.c2me.base.common.threadstate;

/**
 * Transcribed from upstream C2ME (bundled in SuperChunk) src/main/java/dev/superchunk/com/ishland/c2me/base/common/threadstate/SyncLoadWork.java (q-superchunk-port-0248, 2026-12-13). Unverified transcription: not compile-checked or runtime-tested yet.
 *
 * <p>1.12.2 adaptations (tag degradation): upstream record fields
 * {@code ServerLevel world}, {@code ChunkPos chunkPos} and
 * {@code ChunkStatus targetStatus} are 1.21-only types absent on 1.12.2, so
 * they are degraded to plain tags — {@code String world} (dimension/world
 * name tag), {@code int chunkX}/{@code int chunkZ}, {@code String
 * targetStatus} (status name tag). Record expanded to a plain final class
 * (record-style accessors kept). Upstream {@code TimeUtil.formatElapsedTime}
 * (not transcribed in this task) replaced with a local minimal elapsed
 * formatter. No 1.21 C2ME internal types are referenced.
 */
public final class SyncLoadWork implements RunningWork {

    private final String world;
    private final int chunkX;
    private final int chunkZ;
    private final String targetStatus;
    private final boolean create;
    private final long startTime;

    public SyncLoadWork(String world, int chunkX, int chunkZ, String targetStatus, boolean create, long startTime) {
        this.world = world;
        this.chunkX = chunkX;
        this.chunkZ = chunkZ;
        this.targetStatus = targetStatus;
        this.create = create;
        this.startTime = startTime;
    }

    public SyncLoadWork(String world, int chunkX, int chunkZ, String targetStatus, boolean create) {
        this(world, chunkX, chunkZ, targetStatus, create, System.nanoTime());
    }

    public String world() {
        return world;
    }

    public int chunkX() {
        return chunkX;
    }

    public int chunkZ() {
        return chunkZ;
    }

    public String targetStatus() {
        return targetStatus;
    }

    public boolean create() {
        return create;
    }

    public long startTime() {
        return startTime;
    }

    @Override
    public String toString() {
        return String.format("Sync load chunk (%d,%d) to status %s in world %s (create=%s) (%s elapsed)",
                chunkX, chunkZ, targetStatus, world, create, formatElapsedTime(System.nanoTime() - startTime));
    }

    /** Minimal local stand-in for upstream {@code TimeUtil.formatElapsedTime(long)} (nanos). */
    private static String formatElapsedTime(long nanos) {
        if (nanos < 0) {
            return nanos + " ns";
        }
        if (nanos < 1000L) {
            return nanos + " ns";
        }
        long micros = nanos / 1000L;
        if (micros < 1000L) {
            return micros + " us";
        }
        long millis = micros / 1000L;
        if (millis < 1000L) {
            return millis + " ms";
        }
        long seconds = millis / 1000L;
        if (seconds < 60L) {
            return seconds + " s";
        }
        return (seconds / 60L) + " min";
    }

}
