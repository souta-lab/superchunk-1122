/*
 * Shared body of the Phase0 async catchers, extracted from the three upstream
 * files transcribed by this wave:
 *   ~/workspace/superchunk-port/upstream-SuperChunk/src/main/java/dev/superchunk/com/ishland/c2me/fixes/general/threading_issues/mixin/asynccatchers/MixinMinecraftServer.java
 *   ~/workspace/superchunk-port/upstream-SuperChunk/src/main/java/dev/superchunk/com/ishland/c2me/fixes/general/threading_issues/mixin/asynccatchers/MixinServerChunkManager.java
 *   ~/workspace/superchunk-port/upstream-SuperChunk/src/main/java/dev/superchunk/com/ishland/c2me/fixes/general/threading_issues/mixin/asynccatchers/MixinThreadedAnvilChunkStorage.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.worldgen.threading;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.World;

import java.util.ConcurrentModificationException;

/**
 * Server-thread-only operation guard (C2ME async catchers, Phase0).
 *
 * <p>Upstream mechanism, preserved: a HEAD injection compares the calling
 * thread against the known server/main thread; on mismatch it builds a
 * {@link ConcurrentModificationException} with the attempted operation in the
 * message, prints its stack trace, and throws that very instance, aborting
 * the guarded call before any server-thread-only state is touched.
 *
 * <p>1.12.2 differences from upstream:
 * <ul>
 *   <li>There is no {@code BlockableEventLoop.mainThreadExecutor} and no
 *       {@code mainThread} field on the chunk manager, and
 *       {@code MinecraftServer.serverThread} is assigned only in
 *       {@code startServerThread}. The expected thread is therefore resolved
 *       through {@link MinecraftServer#getServerThread()} (or a shadowed
 *       {@code serverThread} field), and a {@code null} expected thread means
 *       "cannot determine yet" and skips the check instead of false-firing
 *       during early startup.</li>
 *   <li>Upstream exemptions for Skein dimension-ticker threads
 *       ({@code SkeinCompat.isDimensionTicker} / {@code isDimensionPhaseActive})
 *       are dropped: Skein is a 1.21 dimension-threading mod with no presence
 *       in this 1.12.2 port, and this port's own off-thread workers (the
 *       prefetch pool) never legitimately call any guarded entry point — they
 *       only run {@code IChunkGenerator.generateChunk} under the per-generator
 *       lock, which is not guarded here.</li>
 * </ul>
 */
public final class AsyncCatcher {

    private AsyncCatcher() {
    }

    /**
     * Throws (after printing the stack trace, as upstream does) unless the
     * current thread is {@code expectedThread}. A {@code null} expected thread
     * skips the check: in 1.12.2 {@code serverThread} is not yet assigned
     * before {@code startServerThread}, and firing then would be a false
     * positive against the startup thread itself.
     */
    public static void requireOnServerThread(Thread expectedThread, String operation) {
        if (expectedThread == null || Thread.currentThread() == expectedThread) {
            return;
        }
        ConcurrentModificationException exception = new ConcurrentModificationException(
                "Attempted to call " + operation + " outside the exclusive server-thread phase"
                        + " (current thread: " + Thread.currentThread().getName() + ")");
        exception.printStackTrace();
        throw exception;
    }

    /** Server-thread check resolved through the server's own thread reference. */
    public static void requireOnServerThread(MinecraftServer server, String operation) {
        if (server == null) {
            return;
        }
        requireOnServerThread(server.getServerThread(), operation);
    }

    /** Server-thread check resolved through a world's server reference. */
    public static void requireOnServerThread(World world, String operation) {
        if (world == null) {
            return;
        }
        requireOnServerThread(world.getMinecraftServer(), operation);
    }
}
