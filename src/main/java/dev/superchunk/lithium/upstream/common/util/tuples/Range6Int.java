package dev.superchunk.lithium.upstream.common.util.tuples;

import java.util.Objects;

/**
 * 1.12.2 adaptation: was a record; plain final class with record-style accessors.
 */
public final class Range6Int {
    private final int negativeX;
    private final int negativeY;
    private final int negativeZ;
    private final int positiveX;
    private final int positiveY;
    private final int positiveZ;

    public Range6Int(int negativeX, int negativeY, int negativeZ, int positiveX, int positiveY, int positiveZ) {
        this.negativeX = negativeX;
        this.negativeY = negativeY;
        this.negativeZ = negativeZ;
        this.positiveX = positiveX;
        this.positiveY = positiveY;
        this.positiveZ = positiveZ;
    }

    public int negativeX() {
        return this.negativeX;
    }

    public int negativeY() {
        return this.negativeY;
    }

    public int negativeZ() {
        return this.negativeZ;
    }

    public int positiveX() {
        return this.positiveX;
    }

    public int positiveY() {
        return this.positiveY;
    }

    public int positiveZ() {
        return this.positiveZ;
    }

    @Override
    public boolean equals(Object obj) {
        if (obj == this) {
            return true;
        }
        if (obj == null || obj.getClass() != this.getClass()) {
            return false;
        }
        Range6Int that = (Range6Int) obj;
        return this.negativeX == that.negativeX && this.negativeY == that.negativeY && this.negativeZ == that.negativeZ
                && this.positiveX == that.positiveX && this.positiveY == that.positiveY && this.positiveZ == that.positiveZ;
    }

    @Override
    public int hashCode() {
        return Objects.hash(this.negativeX, this.negativeY, this.negativeZ, this.positiveX, this.positiveY, this.positiveZ);
    }

    @Override
    public String toString() {
        return "Range6Int[negativeX=" + this.negativeX + ", negativeY=" + this.negativeY + ", negativeZ=" + this.negativeZ
                + ", positiveX=" + this.positiveX + ", positiveY=" + this.positiveY + ", positiveZ=" + this.positiveZ + ']';
    }
}
