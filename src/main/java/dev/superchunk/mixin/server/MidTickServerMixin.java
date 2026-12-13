package dev.superchunk.mixin.server;

import dev.superchunk.scheduler.ServerMidTickTask;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.WorldServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import java.util.Queue;
import java.util.concurrent.FutureTask;

/**
 * Transcribed from upstream C2ME (bundled in SuperChunk) com/ishland/c2me/opts/scheduling/mixin/mid_tick_chunk_tasks/MixinMinecraftServer.java (q-superchunk-port-0248, 2026-12-13). Unverified transcription: not compile-checked or runtime-tested yet.
 *
 * <p>Intent preserved: during a server tick, periodically (upstream default
 * interval 100_000 ns) use spare mid-tick moments to poll pending chunk/server
 * work so chunk loading/generation tasks advance inside the tick loop instead
 * of only at tick boundaries.
 *
 * <p>Integration of the upstream mid-tick call sites (brief: integrate the
 * 1.12.2-equivalent portion here, drop the rest with reasons):
 * <ul>
 *   <li>Upstream {@code MixinServerChunkManager} (inject after each
 *       {@code ServerLevel.tickChunk} invoke inside
 *       {@code ServerChunkCache.tickChunks}): integrated as
 *       {@code MidTickChunkProviderMixin} on
 *       {@code ChunkProviderServer.tick} — the 1.12.2 chunk-tick entry
 *       point. This is the one call site with a real 1.12.2 counterpart.</li>
 *   <li>Upstream {@code MixinServerWorld} ({@code tickBlock}/{@code tickFluid}
 *       RETURN on ServerLevel): dropped. 1.12.2 {@code WorldServer} has no
 *       tickBlock/tickFluid split methods (block/fluid ticking is folded into
 *       the monolithic {@code WorldServer.tick()}), and a MinecraftServer
 *       mixin cannot hook WorldServer methods anyway — that would need its
 *       own mixin file, which is outside this brief's deliverable list.</li>
 *   <li>Upstream {@code MixinWorld} ({@code guardEntityTick} TAIL on Level):
 *       dropped for the same two reasons: 1.12.2 {@code World} has no
 *       {@code guardEntityTick} (entity ticking goes through
 *       {@code WorldServer.updateEntity} / {@code World.updateEntityWithOptionalForce}
 *       in MCP naming), and the hook target is not MinecraftServer.</li>
 * </ul>
 *
 * <p>1.12.2 adaptations (unverified):
 * <ul>
 *   <li>Upstream polls the chunk manager's main-thread executor
 *       ({@code IServerChunkManager.getMainThreadExecutor().pollTask()}).
 *       1.12.2 has no {@code pollTask()} anywhere (verified against MCP
 *       stable_39: the name does not exist) and {@code ChunkProviderServer}
 *       has no task executor — chunk work is synchronous in
 *       {@code provideChunk} (or handled by this mod's own prefetch pool,
 *       which exposes no generic poll). The transcription therefore drains
 *       one entry of the server's own scheduled-task queue
 *       ({@code MinecraftServer.futureTaskQueue}, MCP field_175589_i,
 *       backing {@code addScheduledTask}) — the only pollable task queue
 *       in 1.12.2 — keeping the throttling/thread-check shape.</li>
 *   <li>Enable toggle/interval: upstream
 *       {@code Config.midTickChunkTasksInterval} (default 100_000 ns, -1
 *       disables). {@code SuperChunkConfig} has no such key yet, so both are
 *       constants here (config side intentionally not modified).</li>
 * </ul>
 */
@Mixin(MinecraftServer.class)
public abstract class MidTickServerMixin implements ServerMidTickTask {

    // Upstream: generalOptimizations.midTickChunkTasksInterval, default
    // 100_000 ns (-1 disables). No SuperChunkConfig key yet — constant true /
    // upstream default interval until one is added (config not modified).
    @Unique
    private static final boolean SUPERCHUNK_MID_TICK_ENABLED = true;
    @Unique
    private static final long SUPERCHUNK_MID_TICK_INTERVAL_NANOS = 100_000L;

    // Field names verified against MCP stable_39 fields.csv:
    // serverThread = field_175590_aa, futureTaskQueue = field_175589_i.
    @Shadow
    private Thread serverThread;

    @Shadow
    private Queue<FutureTask<?>> futureTaskQueue;

    /** Drains one scheduled task, mirroring upstream pollTask() semantics. */
    @Unique
    private boolean superchunk$pollOneScheduledTask() {
        FutureTask<?> task = this.futureTaskQueue == null ? null : this.futureTaskQueue.poll();
        if (task == null) {
            return false;
        }
        task.run();
        return true;
    }

    @Unique
    private long superchunk$midTickChunkTasksLastRun = System.nanoTime();

    @Override
    public void executeTasksMidTick(WorldServer world) {
        if (!SUPERCHUNK_MID_TICK_ENABLED) {
            return;
        }
        if (world == null) {
            return;
        }
        if (this.serverThread != null && this.serverThread != Thread.currentThread()) {
            return;
        }
        if (System.nanoTime() - this.superchunk$midTickChunkTasksLastRun
                < SUPERCHUNK_MID_TICK_INTERVAL_NANOS) {
            return;
        }
        // Upstream polls the ServerChunkManager main-thread executor here;
        // 1.12.2 has no such executor on ChunkProviderServer (see class
        // javadoc), so one scheduled task is drained instead.
        this.superchunk$pollOneScheduledTask();
        this.superchunk$midTickChunkTasksLastRun = System.nanoTime();
    }

}
