package dev.superchunk.mixin.server;

import dev.superchunk.scheduler.ChunkLoaderIdleAutosave;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.WorldServer;
import net.minecraft.world.gen.ChunkProviderServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Queue;
import java.util.concurrent.FutureTask;

/**
 * Transcribed from upstream C2ME (bundled in SuperChunk) com/ishland/c2me/opts/scheduling/mixin/idle_tasks/autosave/enhanced_autosave/MixinMinecraftServer.java (q-superchunk-port-0248, 2026-12-13). Unverified transcription: not compile-checked or runtime-tested yet.
 *
 * <p>Intent preserved from upstream: when the server has no scheduled task to
 * run (idle gap before the next tick), spend that spare time advancing chunk
 * saving one chunk per poll instead of bursting all saves inside a tick
 * (upstream {@code Config.AutoSaveMode.ENHANCED}).
 *
 * <p>1.12.2 adaptations (all unverified, see deviation report
 * q-superchunk-port-0248):
 * <ul>
 *   <li>Upstream targets {@code MinecraftServer.pollTask()} via MixinExtras
 *       {@code @ModifyReturnValue} and always returns {@code false} (no task
 *       ran) after trying one autosave step. 1.12.2 has no {@code pollTask()}
 *       at all (verified against MCP stable_39: the name does not exist);
 *       the idle gap upstream hooks is the post-tick wait inside the server
 *       run loop, which 1.12.2 does not expose as a method. The closest
 *       hookable point is the RETURN of {@code MinecraftServer.tick()}
 *       (MCP func_71217_p): when the scheduled-task queue
 *       ({@code futureTaskQueue}) is empty at tick end, one autosave step
 *       per world is attempted. This is coarser than upstream (bounded to
 *       one step per world per tick instead of looping over the whole idle
 *       gap) — a deliberate, noted deviation.</li>
 *   <li>{@code getAllLevels()} / {@code ServerTickRateManager} /
 *       {@code nextTickTimeNanos} / {@code haveTime()} /
 *       {@code ReentrantBlockableEventLoop} have no 1.12.2 counterparts.
 *       Levels are enumerated from the shadowed {@code worlds} array
 *       (MCP field_71305_c).</li>
 *   <li>Upstream's {@code SkeinCompat.isDimensionPhaseActive()} guard (a
 *       SuperChunk-upstream-only parallel-dimension coordinator) does not
 *       exist on the 1.12.2 side and is dropped; the server-thread check
 *       below keeps the "only the server thread touches loaders" property.</li>
 *   <li>Enable toggle: upstream {@code Config.autoSaveMode} (default
 *       ENHANCED). {@code SuperChunkConfig} has no such key yet, so this is a
 *       constant {@code true} (config side intentionally not modified).</li>
 * </ul>
 */
@Mixin(MinecraftServer.class)
public abstract class EnhancedAutosaveServerMixin {

    // Upstream: Config.autoSaveMode == ENHANCED (the upstream default).
    // SuperChunkConfig (1.12.2 side) has no autosave-mode key yet; constant
    // true until one is added (q-superchunk-port-0248, config not modified).
    @Unique
    private static final boolean SUPERCHUNK_ENHANCED_AUTOSAVE_ENABLED = true;

    // Field names verified against MCP stable_39 fields.csv:
    // serverThread = field_175590_aa, futureTaskQueue = field_175589_i,
    // worlds = field_71305_c (upstream getAllLevels() has no equivalent).
    @Shadow
    private Thread serverThread;

    @Shadow
    private Queue<FutureTask<?>> futureTaskQueue;

    @Shadow
    private WorldServer[] worlds;

    /**
     * @author ishland
     * @reason improve task execution when waiting for next tick (upstream)
     */
    @Inject(method = "tick", at = @At("RETURN"))
    private void superchunk$postTick(CallbackInfo ci) {
        if (!SUPERCHUNK_ENHANCED_AUTOSAVE_ENABLED) {
            return;
        }
        if (this.serverThread != null && this.serverThread != Thread.currentThread()) {
            return;
        }
        // Upstream only saves while no scheduled task ran; 1.12.2 drains
        // futureTaskQueue inside tick(), so a non-empty queue at RETURN
        // means real work is still pending and saving stays out of the way.
        if (this.futureTaskQueue != null && !this.futureTaskQueue.isEmpty()) {
            return;
        }
        WorldServer[] worlds = this.worlds;
        if (worlds == null) {
            return;
        }
        for (WorldServer serverWorld : worlds) {
            if (serverWorld == null) {
                continue;
            }
            // World.getChunkProvider() is MCP func_72863_F;
            // ChunkProviderServer.chunkLoader is proven by the existing
            // ChunkProviderServerMixin shadow.
            if (serverWorld.getChunkProvider() instanceof ChunkProviderServer) {
                Object loader = ((ChunkProviderServer) serverWorld.getChunkProvider()).chunkLoader;
                if (loader instanceof ChunkLoaderIdleAutosave) {
                    ((ChunkLoaderIdleAutosave) loader).superchunk$runOneChunkAutoSave();
                }
            }
        }
    }

}
