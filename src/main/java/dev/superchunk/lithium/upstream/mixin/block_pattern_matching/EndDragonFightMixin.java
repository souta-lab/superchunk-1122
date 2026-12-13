package dev.superchunk.lithium.upstream.mixin.block_pattern_matching;

import dev.superchunk.lithium.upstream.common.world.block_pattern_matching.BlockPatternExtended;
import net.minecraft.block.state.pattern.BlockPattern;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.WorldServer;
import net.minecraft.world.end.DragonFightManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// 1.12.2 MCP: EndDragonFight -> DragonFightManager、ServerLevel -> WorldServer、
// コンストラクタは (WorldServer, NBTTagCompound) で portalPattern フィールド名は同名。
@Mixin(DragonFightManager.class)
public class EndDragonFightMixin {

    @Shadow
    @Final
    private BlockPattern portalPattern;

    @Inject(
            method = "<init>(Lnet/minecraft/world/WorldServer;Lnet/minecraft/nbt/NBTTagCompound;)V", at = @At("RETURN")
    )
    private void setPatternToDragonPattern(WorldServer worldServer, NBTTagCompound compound, CallbackInfo ci) {
        //Small todo: Find a way to not hardcode this, as this breaks mod compatibility when modifying the exit portal pattern
        // BlockPatternMixin が切り離されている間は portalPattern が Extended を実装しないため、ガード付きで呼ぶ。
        if (this.portalPattern instanceof BlockPatternExtended) {
            ((BlockPatternExtended) this.portalPattern).lithium$setRequiredBlock(Blocks.BEDROCK, 41);
        }
    }
}
