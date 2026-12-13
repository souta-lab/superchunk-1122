package dev.superchunk.notickvd.common;

/**
 * Implemented by the ext-render-distance network handler mixins so
 * {@link ServerExtNetworking} can push a sticky per-connection render
 * distance onto whichever handler type delivered the payload.
 */
public interface IRenderDistanceOverride {

    void c2me_notickvd$setRenderDistance(int renderDistance);
}
