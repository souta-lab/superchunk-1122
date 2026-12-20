package dev.superchunk.worldgen;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.Chunk;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * q-superchunk-port-0458: populate-phase split hashes.
 *
 * The four terr components (sections / blocksOnly / blockLight / skyLight)
 * are exactly {@link TerrBaseSplitHash} applied to the chunk state AFTER
 * populate, so a terr-vs-populate comparison shares one hash definition.
 * Populate additionally creates tile entities (chests, spawners, ...),
 * which the block hash cannot see; {@link #tileEntityHash(Chunk)} covers
 * them deterministically (positions sorted, class id + NBT payload mixed
 * with the same FNV-1a 64 primitive as TerrBaseSplitHash).
 */
public final class PopulateSplitHash {

    private PopulateSplitHash() {}

    public static long sectionsHash(Chunk chunk) {
        return TerrBaseSplitHash.sectionsHash(chunk);
    }

    public static long blocksOnlyHash(Chunk chunk) {
        return TerrBaseSplitHash.blocksOnlyHash(chunk);
    }

    public static long blockLightHash(Chunk chunk) {
        return TerrBaseSplitHash.blockLightHash(chunk);
    }

    public static long skyLightHash(Chunk chunk) {
        return TerrBaseSplitHash.skyLightHash(chunk);
    }

    private static long mix(long h, long v) {
        for (int i = 0; i < 8; i++) {
            h ^= (v >>> (i * 8)) & 0xffL;
            h *= 0x100000001b3L;
        }
        return h;
    }

    private static long mixBytes(long h, byte[] data) {
        for (byte b : data) {
            h ^= b & 0xffL;
            h *= 0x100000001b3L;
        }
        return h;
    }

    public static long tileEntityHash(Chunk chunk) {
        long h = 0xcbf29ce484222325L;
        Map<BlockPos, TileEntity> map = chunk.getTileEntityMap();
        List<BlockPos> positions = new ArrayList<>(map.keySet());
        positions.sort(Comparator.comparingInt(BlockPos::getX)
                .thenComparingInt(BlockPos::getY)
                .thenComparingInt(BlockPos::getZ));
        h = mix(h, positions.size());
        for (BlockPos pos : positions) {
            TileEntity te = map.get(pos);
            h = mix(h, pos.getX());
            h = mix(h, pos.getY());
            h = mix(h, pos.getZ());
            Object id = TileEntity.getKey(te.getClass());
            h = mixBytes(h, (id == null ? te.getClass().getName() : id.toString())
                    .getBytes(StandardCharsets.UTF_8));
            NBTTagCompound nbt = te.writeToNBT(new NBTTagCompound());
            h = mixBytes(h, nbt.toString().getBytes(StandardCharsets.UTF_8));
        }
        return h;
    }
}
