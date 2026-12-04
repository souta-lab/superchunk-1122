package dev.superchunk;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * Mixin config plugin for SuperChunk 1.12.2.
 *
 * <p>Implements the upstream stand-down discipline: if an incompatible mod that replaces the same
 * subsystem is detected on the classpath (e.g. CubicChunks for chunk height/storage, Alfheim or
 * Phosphor for lighting), SuperChunk stands down the overlapping mixin group rather than crashing.
 */
public final class SuperChunkMixinPlugin implements IMixinConfigPlugin {

    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-Mixin");

    private boolean hasCubicChunks;
    private boolean hasExternalLightingMod;

    @Override
    public void onLoad(String mixinPackage) {
        this.hasCubicChunks = isClassPresent("io.github.opencubicchunks.cubicchunks.core.CubicChunks");
        this.hasExternalLightingMod =
                isClassPresent("dev.redstudio.alfheim.Alfheim")
                        || isClassPresent("me.jellysquid.mods.phosphor.mod.PhosphorMod");

        if (this.hasCubicChunks) {
            LOGGER.info("Detected CubicChunks; standing down SuperChunk chunk-storage mixins.");
        }
        if (this.hasExternalLightingMod) {
            LOGGER.info("Detected Alfheim/Phosphor; standing down SuperChunk lighting mixins.");
        }
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (this.hasCubicChunks && (mixinClassName.contains(".mixin.worldgen.")
                || mixinClassName.contains(".mixin.chunkio.")
                || mixinClassName.contains(".mixin.server."))) {
            return false;
        }
        if (this.hasExternalLightingMod && mixinClassName.contains(".mixin.lighting.")) {
            return false;
        }
        return true;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    private static boolean isClassPresent(String className) {
        String resource = className.replace('.', '/') + ".class";
        return SuperChunkMixinPlugin.class.getClassLoader().getResource(resource) != null;
    }
}
