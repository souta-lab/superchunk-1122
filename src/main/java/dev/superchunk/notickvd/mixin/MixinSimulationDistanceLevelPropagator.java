package dev.superchunk.notickvd.mixin;

import net.minecraft.world.WorldServer;
import org.spongepowered.asm.mixin.Mixin;

/**
 * 1.12.2 transcription of upstream
 * {@code notickvd.mixin.MixinSimulationDistanceLevelPropagator}.
 *
 * <p>Upstream targeted 1.21 {@code TickingTracker} (the simulation-distance
 * level propagator) and bumped its level constants 33/34 by one so the
 * no-tick ring (view distance + 1) still classified as ticking-eligible.
 *
 * <p>TODO(1122): 1.12.2 has no TickingTracker and no simulation distance at
 * all - every loaded chunk ticks, and the no-tick ring is produced by
 * PlayerChunkMap tracking plus this module's loader. There is no level
 * constant to bump; the mixin is retained as a registered no-op so the
 * upstream file is not lost and the integration stage has a named place to
 * hang an equivalent adjustment if a simulation-distance notion is ever
 * backported to the 1.12.2 tree.
 */
@Mixin(WorldServer.class)
public abstract class MixinSimulationDistanceLevelPropagator {
}
