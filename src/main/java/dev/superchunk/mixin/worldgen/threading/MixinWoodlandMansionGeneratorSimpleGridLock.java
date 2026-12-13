/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/mixin/threading/MixinWoodlandMansionGeneratorMansionParameters.java
 * Transcribed 2026-12-13 for q-0243; adapted 2026-12-13 for q-0257.
 */
package dev.superchunk.mixin.worldgen.threading;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * 1.12.2 adaptation: upstream substitutes a lock-guarded subclass
 * (ConcurrentFlagMatrix extends SimpleGrid) at Grid construction. SimpleGrid
 * is package-private in 1.12.2, so neither the subclass nor a typed
 * {@code @Redirect} handler compiles from this package. Equivalent semantics
 * are applied in place instead: every SimpleGrid accessor is wrapped in the
 * same ReentrantReadWriteLock discipline (write lock for set/setIf, read lock
 * for get/edgesTo). Reentrancy matches the subclass version: the 5-arg set
 * delegates to the 3-arg set, setIf delegates to get/set, and edgesTo
 * delegates to get, all on the same thread.
 */
@Mixin(targets = "net.minecraft.world.gen.structure.WoodlandMansionPieces$SimpleGrid")
public class MixinWoodlandMansionGeneratorSimpleGridLock {

    @Unique
    private final ReentrantReadWriteLock superchunk$rwLock = new ReentrantReadWriteLock();

    @Inject(method = "set(III)V", at = @At("HEAD"))
    private void superchunk$lockSet(int i, int j, int value, CallbackInfo info) {
        this.superchunk$rwLock.writeLock().lock();
    }

    @Inject(method = "set(III)V", at = @At("RETURN"))
    private void superchunk$unlockSet(int i, int j, int value, CallbackInfo info) {
        this.superchunk$rwLock.writeLock().unlock();
    }

    @Inject(method = "set(IIIII)V", at = @At("HEAD"))
    private void superchunk$lockSetRect(int i0, int j0, int i1, int j1, int value, CallbackInfo info) {
        this.superchunk$rwLock.writeLock().lock();
    }

    @Inject(method = "set(IIIII)V", at = @At("RETURN"))
    private void superchunk$unlockSetRect(int i0, int j0, int i1, int j1, int value, CallbackInfo info) {
        this.superchunk$rwLock.writeLock().unlock();
    }

    @Inject(method = "setIf(IIII)V", at = @At("HEAD"))
    private void superchunk$lockSetIf(int i, int j, int expected, int newValue, CallbackInfo info) {
        this.superchunk$rwLock.writeLock().lock();
    }

    @Inject(method = "setIf(IIII)V", at = @At("RETURN"))
    private void superchunk$unlockSetIf(int i, int j, int expected, int newValue, CallbackInfo info) {
        this.superchunk$rwLock.writeLock().unlock();
    }

    @Inject(method = "get(II)I", at = @At("HEAD"))
    private void superchunk$lockGet(int i, int j, CallbackInfoReturnable<Integer> info) {
        this.superchunk$rwLock.readLock().lock();
    }

    @Inject(method = "get(II)I", at = @At("RETURN"))
    private void superchunk$unlockGet(int i, int j, CallbackInfoReturnable<Integer> info) {
        this.superchunk$rwLock.readLock().unlock();
    }

    @Inject(method = "edgesTo(III)Z", at = @At("HEAD"))
    private void superchunk$lockEdgesTo(int i, int j, int value, CallbackInfoReturnable<Boolean> info) {
        this.superchunk$rwLock.readLock().lock();
    }

    @Inject(method = "edgesTo(III)Z", at = @At("RETURN"))
    private void superchunk$unlockEdgesTo(int i, int j, int value, CallbackInfoReturnable<Boolean> info) {
        this.superchunk$rwLock.readLock().unlock();
    }
}
