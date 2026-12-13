// q-superchunk-port-0263 (1.12.2 adaptation): net.minecraft.core.SectionPos does not exist in
// 1.12.2. This is a minimal value type carrying the section coordinates the block-tracking
// code needs; packing delegates to Pos.SectionCoord so the bit layout stays identical to the
// one already used by the rest of the port (see Pos).
package dev.superchunk.lithium.upstream.common.util;

public final class SectionPos {
    private final int x;
    private final int y;
    private final int z;

    private SectionPos(int x, int y, int z) {
        this.x = x;
        this.y = y;
        this.z = z;
    }

    public static SectionPos of(int x, int y, int z) {
        return new SectionPos(x, y, z);
    }

    public static SectionPos of(long packed) {
        return new SectionPos(Pos.SectionCoord.x(packed), Pos.SectionCoord.y(packed), Pos.SectionCoord.z(packed));
    }

    public static long asLong(int x, int y, int z) {
        return Pos.SectionCoord.asLong(x, y, z);
    }

    public static int blockToSectionCoord(int blockCoord) {
        return Pos.ChunkCoord.fromBlockCoord(blockCoord);
    }

    public long asLong() {
        return Pos.SectionCoord.asLong(this.x, this.y, this.z);
    }

    public int getX() {
        return this.x;
    }

    public int getY() {
        return this.y;
    }

    public int getZ() {
        return this.z;
    }

    @Override
    public boolean equals(Object obj) {
        if (obj == this) return true;
        if (!(obj instanceof SectionPos)) return false;
        SectionPos other = (SectionPos) obj;
        return this.x == other.x && this.y == other.y && this.z == other.z;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(this.asLong());
    }

    @Override
    public String toString() {
        return "SectionPos[" + this.x + ", " + this.y + ", " + this.z + "]";
    }
}
