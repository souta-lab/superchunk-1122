package dev.superchunk.lithium.upstream.mixin.collections.block_entity_tickers;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;

// 1.12.2 MCP: LevelChunk -> Chunk。1.21 の tickersInLevel
// (Map<BlockPos, ?>) は 1.12.2 にはなく、相当する位置->タイルエンティティの
// マップは tileEntities である。コンストラクタ (World, ChunkPrimer, int, int)
// は (World, int, int) へ委譲するため、後者への注入で両経路を覆う。
@Mixin(Chunk.class)
public class LevelChunkMixin {
    @Mutable
    @Shadow
    @Final
    private Map<BlockPos, TileEntity> tileEntities;

    @Inject(
            method = "<init>(Lnet/minecraft/world/World;II)V",
            at = @At("RETURN")
    )
    private void createFastUtilMap(World world, int chunkX, int chunkZ, CallbackInfo ci) {
        this.tileEntities = new Object2ObjectOpenHashMap<>();
    }
}
