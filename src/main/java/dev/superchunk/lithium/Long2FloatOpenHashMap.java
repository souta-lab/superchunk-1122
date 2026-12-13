package dev.superchunk.lithium;

/**
 * Lithium {@code collections} family, re-implemented for 1.12.2
 * (q-superchunk-port-0241): a primitive long→float open-addressing hash
 * map in the style of Lithium's fastutil-derived collections, with no
 * boxing of keys or values and no per-entry node allocation.
 *
 * <p>Linear probing over power-of-two tables, splitmix64-style key
 * spreading, load factor 0.7 with doubling rehash. {@link Float#NaN} is
 * the absent sentinel returned by {@link #get(long)}; stored values must
 * therefore never be NaN (the wired use, End island heights, satisfies
 * this). Not thread-safe: callers confine an instance to one thread or
 * guard it externally, exactly as the vanilla structures it replaces
 * were confined.
 *
 * <p>Original implementation written for this port.
 */
public final class Long2FloatOpenHashMap {

    private static final int DEFAULT_CAPACITY = 64;
    private static final float LOAD_FACTOR = 0.7F;

    private long[] keys;
    private float[] values;
    private boolean[] occupied;
    private int size;
    private int threshold;

    public Long2FloatOpenHashMap() {
        this(DEFAULT_CAPACITY);
    }

    public Long2FloatOpenHashMap(int expectedCapacity) {
        int capacity = DEFAULT_CAPACITY;
        while (capacity < expectedCapacity) {
            capacity <<= 1;
        }
        this.keys = new long[capacity];
        this.values = new float[capacity];
        this.occupied = new boolean[capacity];
        this.threshold = (int) (capacity * LOAD_FACTOR);
    }

    private static int spread(long key) {
        long z = key + 0x9E3779B97F4A7C15L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return (int) (z ^ (z >>> 31));
    }

    /** Returns the stored value, or {@link Float#NaN} when absent. */
    public float get(long key) {
        int mask = this.keys.length - 1;
        int slot = spread(key) & mask;
        while (this.occupied[slot]) {
            if (this.keys[slot] == key) {
                return this.values[slot];
            }
            slot = (slot + 1) & mask;
        }
        return Float.NaN;
    }

    public boolean containsKey(long key) {
        return !Float.isNaN(get(key));
    }

    public void put(long key, float value) {
        if (this.size >= this.threshold) {
            rehash(this.keys.length << 1);
        }
        int mask = this.keys.length - 1;
        int slot = spread(key) & mask;
        while (this.occupied[slot]) {
            if (this.keys[slot] == key) {
                this.values[slot] = value;
                return;
            }
            slot = (slot + 1) & mask;
        }
        this.occupied[slot] = true;
        this.keys[slot] = key;
        this.values[slot] = value;
        this.size++;
    }

    private void rehash(int newCapacity) {
        long[] oldKeys = this.keys;
        float[] oldValues = this.values;
        boolean[] oldOccupied = this.occupied;
        this.keys = new long[newCapacity];
        this.values = new float[newCapacity];
        this.occupied = new boolean[newCapacity];
        this.threshold = (int) (newCapacity * LOAD_FACTOR);
        this.size = 0;
        for (int i = 0; i < oldKeys.length; i++) {
            if (oldOccupied[i]) {
                put(oldKeys[i], oldValues[i]);
            }
        }
    }

    public int size() {
        return this.size;
    }

    public void clear() {
        java.util.Arrays.fill(this.occupied, false);
        this.size = 0;
    }
}
