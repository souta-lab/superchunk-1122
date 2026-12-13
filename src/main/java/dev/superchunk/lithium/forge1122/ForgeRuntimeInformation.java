package dev.superchunk.lithium.forge1122;

import dev.superchunk.lithium.upstream.common.services.PlatformRuntimeInformation;
import net.minecraft.launchwrapper.Launch;
import net.minecraftforge.fml.common.Loader;

import java.io.File;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 1.12.2 / Cleanroom implementation of {@link PlatformRuntimeInformation}
 * (registered in {@code META-INF/services}).
 */
public class ForgeRuntimeInformation implements PlatformRuntimeInformation {

    @Override
    public boolean isDevelopmentEnvironment() {
        Object deobfuscated = Launch.blackboard == null ? null : Launch.blackboard.get("fml.deobfuscatedEnvironment");
        return Boolean.TRUE.equals(deobfuscated);
    }

    @Override
    public Path getGameDirectory() {
        File home = Launch.minecraftHome;
        return home != null ? home.toPath() : Paths.get(".").toAbsolutePath();
    }

    @Override
    public Path getConfigDirectory() {
        try {
            File configDir = Loader.instance().getConfigDir();
            if (configDir != null) {
                return configDir.toPath();
            }
        } catch (Throwable ignored) {
            // Loader not ready yet; fall back to <gameDir>/config.
        }
        return getGameDirectory().resolve("config");
    }

    @Override
    public boolean platformHasEarlyLoadingScreen() {
        // 1.12.2 FML shows its own loading progress, not a Lithium-style early
        // window the config system needs to account for.
        return false;
    }

    @Override
    public boolean platformUsesRefmap() {
        // This port's mixin configs declare mixins.superchunk.refmap.json.
        return true;
    }

    @Override
    public boolean isModInLoadingList(String modId) {
        try {
            return Loader.isModLoaded(modId);
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public boolean usesAlphaMultiplication() {
        // Upstream parity (NeoForge returns true); no 1.12.2 consumer in this
        // tree reads the flag yet.
        return true;
    }
}
