package dev.superchunk.lithium;

import java.util.function.Supplier;

/**
 * C2ME-style object pooling (its {@code alloc} / object-pooling family),
 * re-implemented for 1.12.2 (q-superchunk-port-0241), together with the
 * allocation-avoidance half of Lithium's {@code alloc} category.
 *
 * <p>A minimal array-stack pool: {@link #acquire()} returns a previously
 * released instance when one is available and only allocates on a pool
 * miss; {@link #release(Object)} returns an instance for reuse, dropping
 * it when the pool is full. The pool holds no locks — instances are
 * confined by the caller (the wired use is a {@link ThreadLocal} pool in
 * {@code MinableRuns}, so no synchronisation is needed or wanted on the
 * hot path). Callers must clear any state an instance carries before
 * releasing it; the pool deliberately does not know how to reset the
 * pooled type.
 *
 * <p>Original implementation written for this port.
 */
public final class ObjectPool<T> {

    private final Object[] stack;
    private final Supplier<T> factory;
    private int size;

    public ObjectPool(int capacity, Supplier<T> factory) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.stack = new Object[capacity];
        this.factory = factory;
    }

    @SuppressWarnings("unchecked")
    public T acquire() {
        if (this.size > 0) {
            Object instance = this.stack[--this.size];
            this.stack[this.size] = null;
            return (T) instance;
        }
        return this.factory.get();
    }

    public void release(T instance) {
        if (instance != null && this.size < this.stack.length) {
            this.stack[this.size++] = instance;
        }
    }

    public int size() {
        return this.size;
    }
}
