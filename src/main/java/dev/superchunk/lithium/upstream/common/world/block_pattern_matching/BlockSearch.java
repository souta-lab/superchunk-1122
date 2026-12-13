package dev.superchunk.lithium.upstream.common.world.block_pattern_matching;

import dev.superchunk.lithium.upstream.common.util.Pos;
import dev.superchunk.lithium.upstream.common.util.SectionPos;
import net.minecraft.world.World;
import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.block.state.IBlockState;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import java.util.function.Predicate;

public class BlockSearch {

    public static boolean hasAtLeast(World levelReader, BlockBox searchBox, Block requiredBlock, int requiredBlockCount) {
        Predicate<IBlockState> predicate = blockState -> blockState.getBlock() == requiredBlock;
        for (int chunkX = SectionPos.blockToSectionCoord(searchBox.min().getX()); chunkX <= SectionPos.blockToSectionCoord(searchBox.max().getX()); chunkX++) {
            for (int chunkZ = SectionPos.blockToSectionCoord(searchBox.min().getZ()); chunkZ <= SectionPos.blockToSectionCoord(searchBox.max().getZ()); chunkZ++) {

                Chunk chunk = levelReader.getChunkProvider().getLoadedChunk(chunkX, chunkZ);
                int minSectionYIndex = Pos.SectionYIndex.fromBlockCoord(levelReader, searchBox.min().getY());
                int maxSectionYIndex = Pos.SectionYIndex.fromBlockCoord(levelReader, searchBox.max().getY());
                for (int sectionYIndex = minSectionYIndex; sectionYIndex <= maxSectionYIndex; sectionYIndex++) {
                    if (chunk != null && sectionYIndex >= 0 && sectionYIndex < chunk.getBlockStorageArray().length) {
                        ExtendedBlockStorage section = chunk.getBlockStorageArray()[sectionYIndex];
                        // 1.12.2 adaptation (q-0263): ExtendedBlockStorage has no palette
                        // summary, so maybeHas cannot be answered cheaply; conservatively
                        // treat every non-empty section as matching (never a false negative).
                        if (section != null) {
                            int sectionYCoord = Pos.SectionYCoord.fromSectionIndex(levelReader, sectionYIndex);
                            requiredBlockCount -= countBlocksInBoxInSection(
                                    section,
                                    Math.max(searchBox.min().getX(), chunkX << 4),
                                    Math.max(searchBox.min().getY(), sectionYCoord << 4),
                                    Math.max(searchBox.min().getZ(), chunkZ << 4),
                                    Math.min(searchBox.max().getX(), (chunkX << 4) + 15),
                                    Math.min(searchBox.max().getY(), (sectionYCoord << 4) + 15),
                                    Math.min(searchBox.max().getZ(), (chunkZ << 4) + 15),
                                    requiredBlock, requiredBlockCount
                            );
                            if (requiredBlockCount <= 0) {
                                return true;
                            }
                        }
                    }
                    // 1.12.2 adaptation (q-0263): the VOID_AIR special case is dropped;
                    // void air does not exist in 1.12.2.
                }
            }
        }
        return false;
    }

    public static int countBlocksInBoxInSection(ExtendedBlockStorage section, int minX, int minY, int minZ, int maxX, int maxY, int maxZ, Block requiredBlock, int findMax) {
        int found = 0;
        //Optimized iteration order xzy
        for (int y = minY; y <= maxY; y++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    if (section.get(x & 15, y & 15, z & 15).getBlock() == requiredBlock) {
                        found++;
                        if (found >= findMax) {
                            return found;
                        }
                    }
                }
            }
        }
        return found;
    }
}
