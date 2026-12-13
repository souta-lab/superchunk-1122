package dev.superchunk.lithium.upstream.mixin.experimental.entity.block_caching;

import dev.superchunk.lithium.upstream.common.tracking.block.BlockCache;
import dev.superchunk.lithium.upstream.common.tracking.block.BlockCacheProvider;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// 1.12.2 MCP: 1.21 の Entity.remove(RemovalReason) は存在せず、
// エンティティ除去の相当フックは setDead() である。
@Mixin(Entity.class)
public class EntityMixin implements BlockCacheProvider {
    private final BlockCache blockCache = new BlockCache();

    @Override
    public BlockCache lithium$getBlockCache() {
        return blockCache;
    }

    @Inject(
            method = "setDead",
            at = @At("HEAD")
    )
    private void removeBlockCache(CallbackInfo ci) {
        this.blockCache.remove();
    }
}
