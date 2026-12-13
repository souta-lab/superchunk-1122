package dev.superchunk.lithium.upstream.common.util.tuples;

import java.util.Objects;

/**
 * 1.12.2 adaptation: was a record; plain final class with record-style accessors.
 */
public final class RefIntPair<A> {
    private final A left;
    private final int right;

    public RefIntPair(A left, int right) {
        this.left = left;
        this.right = right;
    }

    public A left() {
        return this.left;
    }

    public int right() {
        return this.right;
    }

    @Override
    public boolean equals(Object obj) {
        if (obj == this) {
            return true;
        }
        if (obj == null || obj.getClass() != this.getClass()) {
            return false;
        }
        RefIntPair<?> that = (RefIntPair<?>) obj;
        return this.left == that.left &&
                this.right == that.right;
    }

    @Override
    public int hashCode() {
        return Objects.hash(System.identityHashCode(this.left), this.right);
    }

    @Override
    public String toString() {
        return "RefIntPair[" +
                "left=" + this.left + ", " +
                "right=" + this.right + ']';
    }
}
