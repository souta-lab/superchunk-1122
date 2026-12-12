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
 *
 * <p>Compat audit 2026-12-12 (q-superchunk-port-0213) findings encoded below:
 * <ul>
 *   <li>UniversalTweaks' {@code UTChunkSavingMixin} injects a cancellable HEAD handler into
 *   {@code AnvilChunkLoader.writeNextIO} — the exact point SuperChunk's async-IO mixin also
 *   cancellable-injects, with its own save queue. Both draining the same save pipeline is a
 *   genuine conflict, so SuperChunk stands down its whole chunkio group when UT is present.</li>
 *   <li>Alfheim and Pulsar are full lighting engines: they {@code @Overwrite} Chunk lighting
 *   methods, cancel vanilla lighting entry points, and hook Chunk construction. SuperChunk's
 *   {@code ChunkFastBuilderMixin} rewrites Chunk construction from the primer, so it stands
 *   down when a lighting engine is present and lets that engine own chunk semantics.</li>
 *   <li>VintageFix (Chunk.getBlockState overwrite, ChunkProviderServer chunk-map swap) and
 *   StellarCore (Chunk TE-cache / alternate-constructor hooks) were audited and have no
 *   injection-point collision with SuperChunk; no stand-down is applied for them.</li>
 * </ul>
 */
public final class SuperChunkMixinPlugin implements IMixinConfigPlugin {

    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-Mixin");

    private boolean hasCubicChunks;
    private boolean hasExternalLightingMod;
    private boolean hasUniversalTweaks;

    @Override
    public void onLoad(String mixinPackage) {
        this.hasCubicChunks = isClassPresent("io.github.opencubicchunks.cubicchunks.core.CubicChunks");
        this.hasExternalLightingMod =
                isClassPresent("dev.redstudio.alfheim.Alfheim")
                        || isClassPresent("me.jellysquid.mods.phosphor.mod.PhosphorMod")
                        || isClassPresent("com.sumirelabs.pulsar.core.RgbMixinSelection");

        if (this.hasCubicChunks) {
            LOGGER.info("Detected CubicChunks; standing down SuperChunk chunk-storage mixins.");
        }
        if (this.hasExternalLightingMod) {
            LOGGER.info("Detected Alfheim/Phosphor/Pulsar; standing down SuperChunk ChunkFastBuilder mixin.");
        }
        this.hasUniversalTweaks = isClassPresent("mod.acgaming.universaltweaks.UniversalTweaks");
        if (this.hasUniversalTweaks) {
            LOGGER.info("Detected UniversalTweaks; standing down SuperChunk chunkio mixins (writeNextIO conflict).");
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
        if (this.hasExternalLightingMod
                && mixinClassName.equals("dev.superchunk.mixin.worldgen.ChunkFastBuilderMixin")) {
            return false;
        }
        if (this.hasUniversalTweaks && mixinClassName.contains(".mixin.chunkio.")) {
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
