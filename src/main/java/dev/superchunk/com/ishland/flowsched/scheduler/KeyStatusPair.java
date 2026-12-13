package dev.superchunk.com.ishland.flowsched.scheduler;

/**
 * A (key, status) pair naming one dependency: the holder for {@code key}
 * must have reached at least {@code status} before the dependent holder
 * may advance. Ported from upstream FlowSched
 * ({@code com.ishland.flowsched.scheduler.KeyStatusPair}) as part of the
 * 1.12.2 chunk-system port (2026-12-13).
 */
public record KeyStatusPair<K, V, Ctx>(K key, ItemStatus<K, V, Ctx> status) {
}
