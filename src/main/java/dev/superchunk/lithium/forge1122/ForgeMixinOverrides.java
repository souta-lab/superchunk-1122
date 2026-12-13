package dev.superchunk.lithium.forge1122;

import dev.superchunk.lithium.upstream.common.config.Option;
import dev.superchunk.lithium.upstream.common.services.PlatformMixinOverrides;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 1.12.2 / Cleanroom implementation of {@link PlatformMixinOverrides}
 * (registered in {@code META-INF/services}).
 *
 * <p>Upstream's NeoForge implementation collects per-mod overrides declared in
 * other mods' {@code neoforge.mods.toml} metadata ({@code lithium:options})
 * plus hard-coded compat rules for 1.21 mods. Neither exists on 1.12.2:
 * {@code mcmod.info} has no such metadata convention, and this port's compat
 * stand-downs are applied directly by {@code SuperChunkMixinPlugin}. The
 * service therefore honestly reports no overrides.
 */
public class ForgeMixinOverrides implements PlatformMixinOverrides {

    @Override
    public void applyLithiumCompat(Map<String, Option> options) {
        // No 1.12.2-side compat rules to apply (see class Javadoc).
    }

    @Override
    public List<MixinOverride> applyModOverrides() {
        return Collections.emptyList();
    }
}
