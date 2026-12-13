package dev.superchunk.scheduler;

import net.minecraft.world.WorldServer;

/**
 * Transcribed from upstream C2ME (bundled in SuperChunk) com/ishland/c2me/opts/scheduling/common/ServerMidTickTask.java (q-superchunk-port-0248, 2026-12-13). Unverified transcription: not compile-checked or runtime-tested yet.
 *
 * <p>Upstream signature is {@code executeTasksMidTick(ServerLevel world)}; the
 * 1.12.2 equivalent of ServerLevel is {@link WorldServer}.
 */
public interface ServerMidTickTask {

    void executeTasksMidTick(WorldServer world);

}
