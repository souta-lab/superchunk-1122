package dev.superchunk.lithium.upstream.mixin.alloc.chunk_random;

import dev.superchunk.lithium.upstream.common.world.ChunkRandomSource;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(World.class)
public class LevelMixin implements ChunkRandomSource {
    // 1.21 Mojang 名の Level.randValue は 1.12.2 MCP では World.updateLCG。
    @Shadow
    protected int updateLCG;

    /**
     * {@inheritDoc}
     */
    @Override
    public void lithium$getRandomPosInChunk(int x, int y, int z, int mask, BlockPos.MutableBlockPos out) {
        this.updateLCG = this.updateLCG * 3 + 1013904223;
        int rand = this.updateLCG >> 2;
        out.setPos(x + (rand & 15), y + (rand >> 16 & mask), z + (rand >> 8 & 15));
    }
}
