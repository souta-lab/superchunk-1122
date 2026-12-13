package dev.superchunk.lithium.upstream.common.util;

import net.minecraft.util.math.BlockPos;

public class Distances {

    public static double getMinChunkToBlockDistanceL2Sq(BlockPos origin, int chunkX, int chunkZ) {
        int chunkMinX = chunkX << 4;
        int chunkMinZ = chunkZ << 4;

        int xDistance = origin.getX() - chunkMinX;
        if (xDistance > 0) {
            xDistance = Math.max(0, xDistance - 15);
        }
        int zDistance = origin.getZ() - chunkMinZ;
        if (zDistance > 0) {
            zDistance = Math.max(0, zDistance - 15);
        }

        return xDistance * xDistance + zDistance * zDistance;
    }

    public static boolean isWithinSquareRadius(BlockPos origin, int radius, BlockPos pos) {
        return Math.abs(pos.getX() - origin.getX()) <= radius &&
                Math.abs(pos.getZ() - origin.getZ()) <= radius;
    }

    public static boolean isWithinCircleRadius(BlockPos origin, double radiusSq, BlockPos pos) {
        double dx = (double) pos.getX() - (double) origin.getX();
        double dy = (double) pos.getY() - (double) origin.getY();
        double dz = (double) pos.getZ() - (double) origin.getZ();
        return dx * dx + dy * dy + dz * dz <= radiusSq;
    }

    public static int getClosestAlongSectionAxis(int originAxis, int chunkAxis) {
        final int chunkMinAxis = chunkAxis << 4;
        return Math.min(Math.max(originAxis, chunkMinAxis), chunkMinAxis + 15);
    }

    public static long getClosestPositionWithinChunk(BlockPos origin, int chunkX, int chunkZ) {
        int x = getClosestAlongSectionAxis(origin.getX(), chunkX);
        int y = origin.getY();
        int z = getClosestAlongSectionAxis(origin.getZ(), chunkZ);
        // 1.12.2 BlockPos packing (same layout as BlockPos.toLong/fromLong)
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (y & 0xFFF) << 26) | ((long) (z & 0x3FFFFFF));
    }
}
