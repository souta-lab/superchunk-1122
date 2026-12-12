package dev.superchunk.worldgen;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.util.BitArray;
import net.minecraft.world.chunk.BlockStateContainer;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.reflect.Field;

/**
 * Bulk {@code ChunkPrimer -> ExtendedBlockStorage} conversion (the 1.12.2 Noisium equivalent).
 *
 * <p>Vanilla {@code Chunk.<init>(World, ChunkPrimer, int, int)} walks all 65,536 positions,
 * calling {@code ChunkPrimer.getBlockState} (a {@code BLOCK_STATE_IDS.getByValue} lookup plus
 * null check) and, for every non-air-material block, {@code ExtendedBlockStorage.set}, which
 * first re-reads the old state to maintain the ref counts. The bulk path here instead:
 *
 * <ul>
 *   <li>reads the primer's raw {@code char[]} directly (char value == {@code BLOCK_STATE_IDS} id),</li>
 *   <li>skips all-air 16x16x16 sections without allocating an {@code ExtendedBlockStorage},</li>
 *   <li>resolves each <em>distinct</em> state of a section exactly once,</li>
 *   <li>registers the distinct states in the section palette up front (palette resizes then
 *       happen on an empty bit array), and packs all 4,096 entries straight into the
 *       {@link BitArray} backing {@code long[]} using the same layout math as
 *       {@code BitArray.setAt},</li>
 *   <li>writes {@code blockRefCount} / {@code tickRefCount} directly with the counts gathered
 *       during the scan, replicating exactly what {@code ExtendedBlockStorage.set} maintains.</li>
 * </ul>
 *
 * <p>Bit-exactness contract (mirrors the vanilla loop 1:1): a position is stored iff the
 * resolved state's material is not {@link Material#AIR}; a {@code null} registry lookup falls
 * back to the air default state, exactly like {@code ChunkPrimer.getBlockState}. Primer states
 * come from the global state registry, so they are already "clean" and the
 * {@code IExtendedBlockState} unwrapping in {@code ExtendedBlockStorage.set} is a no-op for them.
 *
 * <p>If the reflective fast path is unavailable for any reason, the builder falls back to a
 * per-block {@code ExtendedBlockStorage.set} loop that still skips air sections and resolves
 * each distinct state once; the result is identical, only slower.
 */
public final class FastChunkBuilder {

    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-FastChunkBuilder");

    private static final IBlockState AIR = Blocks.AIR.getDefaultState();

    // Reflective accessors, resolved once. Any failure disables the direct-pack fast path.
    // SRG names verified against mcp_stable/39 srg-mcp.srg (FD lines for each owner class):
    // ChunkPrimer.data=field_177860_a, BlockStateContainer.storage=field_186021_b,
    // palette=field_186022_c, bits=field_186024_e, ExtendedBlockStorage.blockRefCount=
    // field_76682_b, tickRefCount=field_76683_c. Production (SRG) jars use these names;
    // dev (MCP) jars use the readable names. Both are tried, in either order.
    private static final Field PRIMER_DATA = field(ChunkPrimer.class, "data", "field_177860_a");
    private static final Field CONTAINER_STORAGE = field(BlockStateContainer.class, "storage", "field_186021_b");
    private static final Field CONTAINER_PALETTE = field(BlockStateContainer.class, "palette", "field_186022_c");
    private static final Field CONTAINER_BITS = field(BlockStateContainer.class, "bits", "field_186024_e");
    private static final Field STORAGE_BLOCK_REF_COUNT = field(ExtendedBlockStorage.class, "blockRefCount", "field_76682_b");
    private static final Field STORAGE_TICK_REF_COUNT = field(ExtendedBlockStorage.class, "tickRefCount", "field_76683_c");
    private static final boolean FAST_PATH = PRIMER_DATA != null && CONTAINER_STORAGE != null
            && CONTAINER_PALETTE != null && CONTAINER_BITS != null
            && STORAGE_BLOCK_REF_COUNT != null && STORAGE_TICK_REF_COUNT != null;

    static {
        if (!FAST_PATH) {
            LOGGER.warn("FastChunkBuilder direct-pack fast path unavailable (reflection failed); "
                    + "using the per-block fallback path.");
        }
    }

    private FastChunkBuilder() {
    }

    private static Field field(Class<?> owner, String name, String... aliases) {
        try {
            Field f;
            try {
                f = owner.getDeclaredField(name);
            } catch (NoSuchFieldException missing) {
                f = null;
                for (String alias : aliases) {
                    try {
                        f = owner.getDeclaredField(alias);
                        break;
                    } catch (NoSuchFieldException ignored) {
                    }
                }
                if (f == null) throw missing;
            }
            f.setAccessible(true);
            return f;
        } catch (Throwable t) {
            LOGGER.warn("FastChunkBuilder: cannot access {}.{}: {}", owner.getSimpleName(), name, t.toString());
            return null;
        }
    }

    /**
     * Fills {@code storageArrays} (the target chunk's 16 section slots) from {@code primer},
     * replicating the vanilla {@code Chunk} primer constructor loop.
     */
    public static void fill(ExtendedBlockStorage[] storageArrays, ChunkPrimer primer, boolean hasSkyLight) {
        char[] data = primerData(primer);
        if (data == null) {
            fillFallback(storageArrays, primer, hasSkyLight);
            return;
        }

        // Scratch buffers reused across sections: distinct raw ids of the current section.
        char[] distinctIds = new char[64];
        int[] distinctCounts = new int[64];

        for (int section = 0; section < 16; ++section) {
            int yBase = section << 4;
            int distinct = 0;
            int nonAirCount = 0;

            // Scan the section once, collecting distinct non-zero ids and their counts.
            // Primer layout: index = x << 12 | z << 8 | y.
            for (int x = 0; x < 16; ++x) {
                for (int z = 0; z < 16; ++z) {
                    int base = (x << 12) | (z << 8) | yBase;
                    for (int y = 0; y < 16; ++y) {
                        char id = data[base | y];
                        if (id == 0) {
                            continue;
                        }
                        ++nonAirCount;
                        int slot = -1;
                        for (int d = 0; d < distinct; ++d) {
                            if (distinctIds[d] == id) {
                                slot = d;
                                break;
                            }
                        }
                        if (slot < 0) {
                            if (distinct == distinctIds.length) {
                                char[] biggerIds = new char[distinctIds.length * 2];
                                int[] biggerCounts = new int[distinctCounts.length * 2];
                                System.arraycopy(distinctIds, 0, biggerIds, 0, distinct);
                                System.arraycopy(distinctCounts, 0, biggerCounts, 0, distinct);
                                distinctIds = biggerIds;
                                distinctCounts = biggerCounts;
                            }
                            slot = distinct++;
                            distinctIds[slot] = id;
                            distinctCounts[slot] = 0;
                        }
                        ++distinctCounts[slot];
                    }
                }
            }

            if (nonAirCount == 0) {
                continue; // Vanilla never allocates storage for an all-air section either.
            }

            // Resolve each distinct id once, applying the vanilla material filter:
            // states whose material is AIR are treated as air (never stored, never counted).
            IBlockState[] states = new IBlockState[distinct];
            int[] effectiveCounts = new int[distinct];
            int tickRefCount = 0;
            int blockRefCount = 0;
            for (int d = 0; d < distinct; ++d) {
                IBlockState state = Block.BLOCK_STATE_IDS.getByValue(distinctIds[d]);
                if (state == null || state.getMaterial() == Material.AIR) {
                    states[d] = AIR;
                    effectiveCounts[d] = 0;
                    continue;
                }
                states[d] = state;
                effectiveCounts[d] = distinctCounts[d];
                blockRefCount += distinctCounts[d];
                if (state.getBlock().getTickRandomly()) {
                    tickRefCount += distinctCounts[d];
                }
            }
            if (blockRefCount == 0) {
                continue; // All ids resolved to air-material states; vanilla stores nothing.
            }

            ExtendedBlockStorage storage = new ExtendedBlockStorage(yBase, hasSkyLight);
            storageArrays[section] = storage;

            if (!fillSectionDirect(storage, data, yBase, distinctIds, states, distinct)) {
                fillSectionPerBlock(storage, data, yBase, distinctIds, states, distinct);
            } else {
                setRefCounts(storage, blockRefCount, tickRefCount);
            }
        }
    }

    /**
     * Direct-pack path: registers the section's distinct states in the palette first
     * (so any palette resize happens while the bit array is still empty), then writes all
     * 4,096 palette ids straight into the backing long array.
     *
     * @return false if the reflective path failed mid-way; caller must use the fallback
     *         (the section is then still empty, because palette registration alone writes
     *         no block data and ref counts have not been touched yet)
     */
    private static boolean fillSectionDirect(ExtendedBlockStorage storage, char[] data, int yBase,
                                               char[] distinctIds, IBlockState[] states, int distinct) {
        if (!FAST_PATH) {
            return false;
        }
        try {
            BlockStateContainer container = storage.getData();
            Object palette = CONTAINER_PALETTE.get(container);

            // Map every raw primer id that can appear in this section to a palette id.
            // Air (id 0 and air-material states) maps to the air palette id.
            int airPaletteId = paletteIdFor(palette, AIR);
            int[] paletteIds = new int[distinct];
            for (int d = 0; d < distinct; ++d) {
                paletteIds[d] = states[d] == AIR ? airPaletteId : paletteIdFor(palette, states[d]);
            }

            // Palette registration may have resized (replaced) the storage; read it afterwards.
            BitArray bits = (BitArray) CONTAINER_STORAGE.get(container);
            int bitsPerEntry = CONTAINER_BITS.getInt(container);
            long[] backing = bits.getBackingLongArray();
            long maxEntryValue = (1L << bitsPerEntry) - 1L;

            for (int x = 0; x < 16; ++x) {
                for (int z = 0; z < 16; ++z) {
                    int primerBase = (x << 12) | (z << 8) | yBase;
                    for (int y = 0; y < 16; ++y) {
                        char id = data[primerBase | y];
                        int paletteId = airPaletteId;
                        if (id != 0) {
                            for (int d = 0; d < distinct; ++d) {
                                if (distinctIds[d] == id) {
                                    paletteId = paletteIds[d];
                                    break;
                                }
                            }
                        }
                        if (paletteId == 0) {
                            continue; // Backing array starts zeroed; air is palette id 0 in practice.
                        }
                        // Container index layout: y << 8 | z << 4 | x. Bit packing identical
                        // to BitArray.setAt, minus the per-call validation.
                        int index = (y << 8) | (z << 4) | x;
                        int bitPos = index * bitsPerEntry;
                        int longIdx = bitPos / 64;
                        int endIdx = ((index + 1) * bitsPerEntry - 1) / 64;
                        int shift = bitPos % 64;
                        backing[longIdx] = backing[longIdx] & ~(maxEntryValue << shift)
                                | ((long) paletteId & maxEntryValue) << shift;
                        if (longIdx != endIdx) {
                            int headBits = 64 - shift;
                            int tailBits = bitsPerEntry - headBits;
                            backing[endIdx] = backing[endIdx] >>> tailBits << tailBits
                                    | ((long) paletteId & maxEntryValue) >> headBits;
                        }
                    }
                }
            }
            return true;
        } catch (Throwable t) {
            LOGGER.warn("FastChunkBuilder direct-pack failed, falling back to per-block fill: {}", t.toString());
            return false;
        }
    }

    /** Fallback: per-block {@code set} with distinct states resolved once. Always correct. */
    private static void fillSectionPerBlock(ExtendedBlockStorage storage, char[] data, int yBase,
                                            char[] distinctIds, IBlockState[] states, int distinct) {
        for (int x = 0; x < 16; ++x) {
            for (int z = 0; z < 16; ++z) {
                int primerBase = (x << 12) | (z << 8) | yBase;
                for (int y = 0; y < 16; ++y) {
                    char id = data[primerBase | y];
                    if (id == 0) {
                        continue;
                    }
                    for (int d = 0; d < distinct; ++d) {
                        if (distinctIds[d] == id) {
                            if (states[d] != AIR) {
                                storage.set(x, y, z, states[d]);
                            }
                            break;
                        }
                    }
                }
            }
        }
    }

    /** Whole-chunk fallback used only if the primer's raw array cannot be accessed at all. */
    private static void fillFallback(ExtendedBlockStorage[] storageArrays, ChunkPrimer primer, boolean hasSkyLight) {
        for (int x = 0; x < 16; ++x) {
            for (int z = 0; z < 16; ++z) {
                for (int y = 0; y < 256; ++y) {
                    IBlockState state = primer.getBlockState(x, y, z);
                    if (state.getMaterial() != Material.AIR) {
                        int section = y >> 4;
                        if (storageArrays[section] == null) {
                            storageArrays[section] = new ExtendedBlockStorage(section << 4, hasSkyLight);
                        }
                        storageArrays[section].set(x, y & 15, z, state);
                    }
                }
            }
        }
    }

    /** Raw primer state IDs, or null when the backing field cannot be resolved. */
    public static char[] primerData(ChunkPrimer primer) {
        if (PRIMER_DATA == null) {
            return null;
        }
        try {
            return (char[]) PRIMER_DATA.get(primer);
        } catch (Throwable t) {
            return null;
        }
    }

    private static int paletteIdFor(Object palette, IBlockState state) throws Exception {
        // IBlockStatePalette.idFor(IBlockState) — invoked via the interface, no reflection needed
        // beyond the palette instance itself.
        return ((net.minecraft.world.chunk.IBlockStatePalette) palette).idFor(state);
    }

    private static void setRefCounts(ExtendedBlockStorage storage, int blockRefCount, int tickRefCount) {
        try {
            STORAGE_BLOCK_REF_COUNT.setInt(storage, blockRefCount);
            STORAGE_TICK_REF_COUNT.setInt(storage, tickRefCount);
        } catch (Throwable t) {
            // Should not happen (FAST_PATH gates this), but keep the counts honest regardless.
            storage.recalculateRefCounts();
        }
    }
}
