package dev.superchunk.mixin.server;

import dev.superchunk.scheduler.ServerMidTickTask;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.WorldServer;
import net.minecraft.world.gen.ChunkProviderServer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Transcribed from upstream C2ME (bundled in SuperChunk) com/ishland/c2me/opts/scheduling/mixin/mid_tick_chunk_tasks/MixinServerChunkManager.java (q-superchunk-port-0248, 2026-12-13). Unverified transcription: not compile-checked or runtime-tested yet.
 *
 * <p>Upstream: after every {@code ServerLevel.tickChunk} invoke inside
 * {@code ServerChunkCache.tickChunks}, call
 * {@code ((ServerMidTickTask) level.getServer()).executeTasksMidTick(level)}.
 *
 * <p>1.12.2 adaptation: {@code ServerChunkCache} is
 * {@code ChunkProviderServer}; its per-tick chunk processing entry is
 * {@code tick()} (MCP stable_39 func_73156_b, verified against the MCP
 * CSVs this build compiles with: it unloads queued chunks and is called
 * once per world tick from {@code WorldServer.tick()}). The upstream
 * per-chunk INVOKE point has no 1.12.2 counterpart, so this transcription
 * injects at RETURN of {@code tick} — coarser than upstream's per-chunk
 * granularity, noted as a deviation. The {@code world} shadow is proven
 * by the existing {@code ChunkProviderServerMixin}.
 *
 * <p>Overlap fact (reported, per brief not merged): this mixin targets the
 * same class as the existing {@code server.ChunkProviderServerMixin}, but a
 * different method ({@code tick} here vs {@code provideChunk} there),
 * so there is no injection-point overlap today. Both sit in the
 * {@code server.} package, so the plugin's CubicChunks stand-down covers
 * both together (no half-applied pair).
 */
@Mixin(ChunkProviderServer.class)
public abstract class MidTickChunkProviderMixin {

    @Shadow
    @Final
    public WorldServer world;

    // Target verified against MCP stable_39: ChunkProviderServer.tick()
    // is func_73156_b and returns boolean, so the callback must be a
    // CallbackInfoReturnable (a plain CallbackInfo here crashed the server
    // with InvalidInjectionException in the q-superchunk-port-0252 smoke,
    // 2026-12-13). World.getMinecraftServer() is func_73046_m
    // (upstream: ServerLevel.getServer()).
    @Inject(method = "tick", at = @At("RETURN"))
    private void superchunk$onPostTickChunks(CallbackInfoReturnable<Boolean> cir) {
        MinecraftServer server = this.world == null ? null : this.world.getMinecraftServer();
        if (server instanceof ServerMidTickTask) {
            ((ServerMidTickTask) server).executeTasksMidTick(this.world);
        }
    }

}
