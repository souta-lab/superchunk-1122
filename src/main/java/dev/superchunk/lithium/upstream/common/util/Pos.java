package dev.superchunk.lithium.upstream.common.util;

import net.minecraft.world.World;

/**
 * 1.12.2 adaptation: 1.12.2 has a fixed build height (0..256, 16 chunk sections) and no
 * {@code LevelHeightAccessor}/{@code SectionPos}; the view parameter is kept for signature compatibility but the
 * values are the 1.12.2 constants. Section-position packing mirrors 1.21's SectionPos.asLong layout
 * (x: 22 bits at shift 42, y: 20 bits at shift 20, z: 20 bits).
 */
public class Pos {

    private static final int HEIGHT = 256;
    private static final int NUM_Y_SECTIONS = 16;

    public static class BlockCoord {
        public static int getYSize(World view) {
            return HEIGHT;
        }

        public static int getMinY(World view) {
            return 0;
        }

        public static int getMaxYInclusive(World view) {
            return HEIGHT - 1;
        }

        public static int getMaxYExclusive(World view) {
            return HEIGHT;
        }

        public static int getMaxInSectionCoord(int sectionCoord) {
            return 15 + getMinInSectionCoord(sectionCoord);
        }

        public static int getMaxYInSectionIndex(World view, int sectionIndex) {
            return getMaxInSectionCoord(SectionYCoord.fromSectionIndex(view, sectionIndex));
        }

        public static int getMinInSectionCoord(int sectionCoord) {
            return sectionCoord << 4;
        }

        public static int getMinYInSectionIndex(World view, int sectionIndex) {
            return getMinInSectionCoord(SectionYCoord.fromSectionIndex(view, sectionIndex));
        }
    }

    public static class ChunkCoord {
        public static int fromBlockCoord(int blockCoord) {
            return blockCoord >> 4;
        }

        public static int fromBlockSize(int i) {
            return i >> 4; //same method as fromBlockCoord, just be clear about coord/size semantic difference
        }
    }

    public static class SectionCoord {
        public static long asLong(int x, int y, int z) {
            return ((long) (x & 0x3FFFFF) << 42) | ((long) (y & 0xFFFFF) << 20) | ((long) (z & 0xFFFFF));
        }

        public static int x(long sectionPos) {
            return (int) (sectionPos >> 42);
        }

        public static int y(long sectionPos) {
            return (int) ((sectionPos << 22) >> 42);
        }

        public static int z(long sectionPos) {
            return (int) ((sectionPos << 44) >> 44);
        }
    }

    public static class SectionYCoord {
        public static int getNumYSections(World view) {
            return NUM_Y_SECTIONS;
        }

        public static int getMinYSection(World view) {
            return 0;
        }

        public static int getMaxYSectionInclusive(World view) {
            return NUM_Y_SECTIONS - 1;
        }

        public static int getMaxYSectionExclusive(World view) {
            return NUM_Y_SECTIONS;
        }

        public static int fromSectionIndex(World view, int sectionCoord) {
            return sectionCoord + SectionYCoord.getMinYSection(view);
        }

        public static int fromBlockCoord(int blockCoord) {
            return blockCoord >> 4;
        }
    }

    public static class SectionYIndex {
        public static int getNumYSections(World view) {
            return NUM_Y_SECTIONS;
        }

        public static int getMinYSectionIndex(World view) {
            return 0;
        }

        public static int getMaxYSectionIndexInclusive(World view) {
            return NUM_Y_SECTIONS - 1;
        }

        public static int getMaxYSectionIndexExclusive(World view) {
            return NUM_Y_SECTIONS;
        }

        public static int fromSectionCoord(World view, int sectionCoord) {
            return sectionCoord - SectionYCoord.getMinYSection(view);
        }

        public static int fromBlockCoord(World view, int blockCoord) {
            return fromSectionCoord(view, blockCoord >> 4);
        }
    }
}
