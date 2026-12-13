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
 * <p>1.12.2 has no TickingTracker and no simulation distance at all, and
 * there is no level constant to bump. Resolution (q-superchunk-port-0277,
 * status separation): the classification upstream expressed as level
 * arithmetic is expressed here as a predicate instead —
 * {@code NoTickChunkStatus.isNoTickOnly} (loader-held and no player entry)
 * — enforced by the tick gates (MixinWorldServerStatusFilter,
 * MixinWorldStatusGates). The ring beyond the entry radius is therefore
 * loaded-but-not-ticking without any propagator. This mixin stays a
 * registered no-op: the upstream file is not lost, and there is nothing
 * left for it to adjust.
 */
@Mixin(WorldServer.class)
public abstract class MixinSimulationDistanceLevelPropagator {
}
