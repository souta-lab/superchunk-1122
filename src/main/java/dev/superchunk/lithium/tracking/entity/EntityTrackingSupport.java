package dev.superchunk.lithium.tracking.entity;

import dev.superchunk.SuperChunkMod;

/**
 * q-superchunk-port-0280: single activity gate for sectioned entity
 * movement tracking, consulted by both the feed hooks
 * (dev.superchunk.mixin.lithium.tracking) and the consumers (hopper
 * tracker registration). The two sides must agree: if the hooks are stood
 * down but a consumer still registered a tracker, the change log would
 * stay silent forever and {@code isUnchangedSince} would turn into a
 * false "unchanged" (missed hopper scans). Consumers therefore treat
 * "no tracker" as "fall back to the vanilla scan", never as "unchanged".
 *
 * <p>CubicChunks replaces chunk storage (the hooks' seats), so the mixin
 * plugin stands the hooks down there; this gate mirrors that decision for
 * the registration side via the same class-presence probe the plugin
 * uses. LoliASM needs no mirror here: it stands down the hopper mixin
 * itself, so no consumer exists under it.
 */
public final class EntityTrackingSupport {

    private static final boolean CUBIC_CHUNKS_PRESENT = isClassPresent("io.github.opencubicchunks.cubicchunks.core.CubicChunks");

    private EntityTrackingSupport() {
    }

    public static boolean isActive() {
        return !CUBIC_CHUNKS_PRESENT && SuperChunkMod.config().lithiumEntityTracking();
    }

    private static boolean isClassPresent(String className) {
        String resource = className.replace('.', '/') + ".class";
        return EntityTrackingSupport.class.getClassLoader().getResource(resource) != null;
    }
}
