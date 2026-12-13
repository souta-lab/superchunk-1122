/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/mixin/threading/MixinStructure.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.mixin.worldgen.threading;

import net.minecraft.world.gen.structure.template.Template;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collections;
import java.util.List;

// 1.21 StructureTemplate.palettes/entityInfoList -> 1.12.2 Template.blocks/entities
// (Template$BlockInfo / Template$EntityInfo lists; 1.12.2 has no Palette structure -
// BasicPalette is per-read palette built on demand, not a stored list field).
@Mixin(Template.class)
public class MixinStructure {

    @Mutable
    @Shadow
    @Final
    private List<Template.BlockInfo> blocks;

    @Mutable
    @Shadow
    @Final
    private List<Template.EntityInfo> entities;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void superchunk$onInit(CallbackInfo ci) {
        this.blocks = Collections.synchronizedList(blocks);
        this.entities = Collections.synchronizedList(entities);
    }

}
