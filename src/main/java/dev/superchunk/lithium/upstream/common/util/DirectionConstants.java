package dev.superchunk.lithium.upstream.common.util;

import net.minecraft.util.EnumFacing;

/**
 * Pre-initialized constants to avoid unnecessary allocations.
 */
public final class DirectionConstants {
    private DirectionConstants() {}

    public static final EnumFacing[] ALL = EnumFacing.values();
    public static final EnumFacing[] VERTICAL = {EnumFacing.DOWN, EnumFacing.UP};
    public static final EnumFacing[] HORIZONTAL = {EnumFacing.WEST, EnumFacing.EAST, EnumFacing.NORTH, EnumFacing.SOUTH};
    public static final byte[] HORIZONTAL_OPPOSITE_INDICES = {1, 0, 3, 2};
}
