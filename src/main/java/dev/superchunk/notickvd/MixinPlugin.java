package dev.superchunk.notickvd;

import dev.superchunk.notickvd.common.Config;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * 1.12.2 transcription of upstream {@code notickvd.MixinPlugin}.
 *
 * <p>Upstream extended C2ME's {@code ModuleMixinPlugin} (module enable gate +
 * ext-render-distance gate). The 1.12.2 tree has no {@code ModuleMixinPlugin};
 * the single {@code mixins.superchunk.json} plugin is
 * {@code dev.superchunk.SuperChunkMixinPlugin}, which delegates its
 * notickvd gate to {@link #shouldApplyNoTickVd(String)} here. This class also
 * remains a valid {@link IMixinConfigPlugin} so it can be named as a plugin
 * directly if a dedicated notickvd mixin config is ever split out.
 */
public class MixinPlugin implements IMixinConfigPlugin {

    /**
     * Gate shared with SuperChunkMixinPlugin: the whole notickvd module is
     * off when {@code notickvd.enabled=false}, and the ext_render_distance
     * mixins additionally require {@code notickvd.enableExtRenderDistanceProtocol}.
     */
    public static boolean shouldApplyNoTickVd(String mixinClassName) {
        if (!Config.peekEnabled()) {
            return false;
        }
        if (mixinClassName.startsWith("dev.superchunk.notickvd.mixin.ext_render_distance.")) {
            return Config.peekEnableExtRenderDistanceProtocol();
        }
        return true;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return shouldApplyNoTickVd(mixinClassName);
    }

    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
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
}
