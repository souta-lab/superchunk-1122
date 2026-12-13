package dev.superchunk.lithium.upstream.common.world;

import net.minecraft.server.level.ChunkHolder;
import net.minecraft.world.chunk.Chunk;

public class ChunkLoadTricks {

    public static Chunk tryRetrieveCurrentlyLoading(ChunkHolder holder) {
        return null; //Overwritten by ChunkLoadTricksMixin, NeoForge only
    }
}
