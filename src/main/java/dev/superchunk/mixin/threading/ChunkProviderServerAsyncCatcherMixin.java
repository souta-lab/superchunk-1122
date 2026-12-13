/*
 * Upstream: ~/workspace/superchunk-port/upstream-SuperChunk/src/main/java/dev/superchunk/com/ishland/c2me/fixes/general/threading_issues/mixin/asynccatchers/MixinServerChunkManager.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.mixin.threading;

import dev.superchunk.worldgen.threading.AsyncCatcher;
import net.minecraft.world.WorldServer;
import net.minecraft.world.gen.ChunkProviderServer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Async catcher for chunk-manager ticking (C2ME {@code threading_issues}, Phase0).
 *
 * <p>Upstream guards {@code ServerChunkCache#tick(BooleanSupplier, boolean)}
 * at HEAD against its {@code mainThread} field (plus a Skein exemption for the
 * level's own dimension-ticker thread, dropped here — see
 * {@link AsyncCatcher}). The 1.12.2 analogue is
 * {@link ChunkProviderServer#tick()}: the per-world chunk tick (unload queue
 * drain and chunk save bookkeeping) that {@code WorldServer} runs once per
 * server tick. 1.12.2 has no {@code mainThread} field on the provider, so the
 * expected thread is resolved through the world:
 * {@code world.getMinecraftServer().getServerThread()}.
 *
 * <p>This is a separate mixin class from the prefetch wiring in
 * {@code dev.superchunk.mixin.server.ChunkProviderServerMixin}; the two never
 * share a file, and this guard fires before {@code tick()} touches the
 * provider's (non-thread-safe) {@code loadedChunks}/{@code droppedChunks}
 * state. The prefetch pool workers never call {@code tick()} — they only run
 * {@code generateChunk} under the per-generator lock — so the guard does not
 * interfere with Phase1 prefetch or off-thread populate.
 */
@Mixin(ChunkProviderServer.class)
public abstract class ChunkProviderServerAsyncCatcherMixin {

    @Shadow
    @Final
    public WorldServer world;

    @Inject(method = "tick", at = @At("HEAD"))
    private void superchunk$preventAsyncTick(
            org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
        AsyncCatcher.requireOnServerThread(this.world, "ChunkProviderServer#tick");
    }
}
