package dev.superchunk.lithium.upstream.mixin.collections.gamerules;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import net.minecraft.world.GameRules;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;

// 1.12.2 MCP: rules は Map<GameRules.Key<?>, GameRules.Value<?>> ではなく
// TreeMap<String, GameRules.Value>。順序に依存する利用箇所は無いため
// Object2ObjectOpenHashMap へ置換する。Map 引数コンストラクタは存在しない。
// GameRules.Value は package-private のため、シャドウは raw 型で受ける
// (フィールドのディスクリプタは Ljava/util/Map; で同じである)。
@Mixin(GameRules.class)
public class GameRulesMixin {
    @Mutable
    @Shadow
    @Final
    @SuppressWarnings("rawtypes")
    private Map rules;

    @Inject(
            method = "<init>()V",
            at = @At("RETURN")
    )
    private void reinitializeMap(CallbackInfo ci) {
        this.rules = new Object2ObjectOpenHashMap<>(this.rules);
    }
}
