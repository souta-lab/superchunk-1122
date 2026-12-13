// q-superchunk-port-0263 (1.12.2 adaptation): net.minecraft.util.AbortableIterationConsumer
// only exists in newer Minecraft versions. This is the same contract (an iteration consumer
// that can request an abort) kept inside the port so consumers compile unchanged in shape.
package dev.superchunk.lithium.upstream.common.util;

public interface AbortableIterationConsumer<T> {

    Continuation accept(T value);

    enum Continuation {
        CONTINUE,
        ABORT
    }
}
