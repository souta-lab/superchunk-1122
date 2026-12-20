package dev.superchunk.worldgen;

import dev.superchunk.chunkio.PhaseTrace;
import net.minecraft.block.Block;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import java.lang.reflect.Method;

/**
 * q-superchunk-port-0448 / 0451 split hashes: exact decomposition of
 * {@link PhaseTrace#sectionsHash(Chunk)} (FNV-1a 64, sections Y0..15,
 * absent=-1 marker, per-section index mix) into blocksOnly / blockLight /
 * skyLight components.
 */
public final class TerrBaseSplitHash {
    private static final Method PHASE_TRACE_SECTIONS_HASH;
    static {
        try {
            Method m = PhaseTrace.class.getDeclaredMethod("sectionsHash", Chunk.class);
            m.setAccessible(true);
            PHASE_TRACE_SECTIONS_HASH = m;
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private TerrBaseSplitHash() {}

    private static long mix(long h, long v) {
        for (int i = 0; i < 8; i++) {
            h ^= (v >>> (i * 8)) & 0xffL;
            h *= 0x100000001b3L;
        }
        return h;
    }

    private static long mixBytes(long h, byte[] data) {
        if (data == null) {
            return mix(h, -2L);
        }
        for (byte b : data) {
            h ^= b & 0xffL;
            h *= 0x100000001b3L;
        }
        return h;
    }

    public static long sectionsHash(Chunk chunk) {
        try {
            return (Long) PHASE_TRACE_SECTIONS_HASH.invoke(null, chunk);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    public static long blocksOnlyHash(Chunk chunk) {
        long h = 0xcbf29ce484222325L;
        ExtendedBlockStorage[] sections = chunk.getBlockStorageArray();
        for (int y = 0; y < sections.length; y++) {
            ExtendedBlockStorage s = sections[y];
            if (s == null) {
                h = mix(h, -1L);
                continue;
            }
            h = mix(h, y);
            for (int dy = 0; dy < 16; dy++) {
                for (int dz = 0; dz < 16; dz++) {
                    for (int dx = 0; dx < 16; dx++) {
                        h = mix(h, Block.getStateId(s.get(dx, dy, dz)));
                    }
                }
            }
        }
        return h;
    }

    public static long blockLightHash(Chunk chunk) {
        long h = 0xcbf29ce484222325L;
        ExtendedBlockStorage[] sections = chunk.getBlockStorageArray();
        for (int y = 0; y < sections.length; y++) {
            ExtendedBlockStorage s = sections[y];
            if (s == null) {
                h = mix(h, -1L);
                continue;
            }
            h = mix(h, y);
            h = mixBytes(h, s.getBlockLight().getData());
        }
        return h;
    }

    public static long skyLightHash(Chunk chunk) {
        long h = 0xcbf29ce484222325L;
        ExtendedBlockStorage[] sections = chunk.getBlockStorageArray();
        for (int y = 0; y < sections.length; y++) {
            ExtendedBlockStorage s = sections[y];
            if (s == null) {
                h = mix(h, -1L);
                continue;
            }
            h = mix(h, y);
            h = mixBytes(h, s.getSkyLight().getData());
        }
        return h;
    }
}
