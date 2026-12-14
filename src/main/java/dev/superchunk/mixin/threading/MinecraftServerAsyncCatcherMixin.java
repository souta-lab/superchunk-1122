/*
 * Upstream: ~/workspace/superchunk-port/upstream-SuperChunk/src/main/java/dev/superchunk/com/ishland/c2me/fixes/general/threading_issues/mixin/asynccatchers/MixinMinecraftServer.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.mixin.threading;

import dev.superchunk.worldgen.threading.AsyncCatcher;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Async catcher for whole-server saves (C2ME {@code threading_issues}, Phase0).
 *
 * <p>Upstream guards two entry points, {@code saveAllChunks} and
 * {@code saveEverything}, each at HEAD against {@code serverThread}
 * (plus a Skein dimension-phase exemption, dropped here — see
 * {@link AsyncCatcher}). 1.12.2 has a single whole-server save entry point,
 * {@link MinecraftServer#saveAllWorlds(boolean)} — used by the periodic
 * autosave, the {@code save-all} command and shutdown alike — so both
 * upstream guards collapse into the one injection below; there is no separate
 * 1.12.2 {@code saveEverything} analogue to transcribe.
 *
 * <p>The upstream {@code tickChildren} HEAD hook
 * ({@code SkeinCompat.beforeTickChildren}) is not transcribed: 1.12.2 has no
 * {@code tickChildren} and no Skein to configure (see {@link AsyncCatcher}).
 */
@Mixin(MinecraftServer.class)
public abstract class MinecraftServerAsyncCatcherMixin {

    @Shadow
    private Thread serverThread;

    @Shadow
    private boolean serverRunning;

    @Inject(method = "saveAllWorlds", at = @At("HEAD"))
    private void superchunk$preventAsyncSaveAllWorlds(boolean silent, CallbackInfo ci) {
        // Vanilla 1.12.2's JVM shutdown hook ("Server Shutdown Thread") calls
        // stopServer() -> saveAllWorlds(false) after serverRunning becomes false.
        if (!this.serverRunning) {
            return;
        }
        AsyncCatcher.requireOnServerThread(this.serverThread,
                "MinecraftServer#saveAllWorlds");
    }
}
