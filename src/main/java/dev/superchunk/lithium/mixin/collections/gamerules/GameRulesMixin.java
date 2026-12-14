package dev.superchunk.lithium.mixin.collections.gamerules;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.GameRules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.ConcurrentHashMap;

/**
 * 1.12.2 port of Lithium's {@code collections.gamerules}:
 * vanilla {@link GameRules} stores rules in a {@link java.util.TreeMap}, so every
 * {@code getBoolean}/{@code getInt}/{@code getString}/{@code hasRule} call performs
 * O(log N) string comparisons. Because 1.12.2 bytecode accesses the {@code rules}
 * field with descriptor {@code Ljava/util/TreeMap;}, replacing the field directly
 * would break bytecode verification; instead we keep lock-free O(1) read-through
 * caches invalidated on {@code addGameRule}, {@code setOrCreateGameRule}, and
 * {@code readFromNBT}.
 */
@Mixin(GameRules.class)
public abstract class GameRulesMixin {

    @Unique
    private final ConcurrentHashMap<String, Boolean> superchunk$boolCache = new ConcurrentHashMap<String, Boolean>(32);

    @Unique
    private final ConcurrentHashMap<String, Integer> superchunk$intCache = new ConcurrentHashMap<String, Integer>(16);

    @Unique
    private final ConcurrentHashMap<String, String> superchunk$strCache = new ConcurrentHashMap<String, String>(32);

    @Unique
    private final ConcurrentHashMap<String, Boolean> superchunk$hasCache = new ConcurrentHashMap<String, Boolean>(32);

    @Unique
    private void superchunk$invalidateCaches() {
        this.superchunk$boolCache.clear();
        this.superchunk$intCache.clear();
        this.superchunk$strCache.clear();
        this.superchunk$hasCache.clear();
    }

    @Inject(method = "addGameRule", at = @At("RETURN"))
    private void superchunk$onAddGameRule(String key, String value, GameRules.ValueType type, CallbackInfo ci) {
        this.superchunk$invalidateCaches();
    }

    @Inject(method = "setOrCreateGameRule", at = @At("RETURN"))
    private void superchunk$onSetOrCreateGameRule(String key, String ruleValue, CallbackInfo ci) {
        this.superchunk$invalidateCaches();
    }

    @Inject(method = "readFromNBT", at = @At("RETURN"))
    private void superchunk$onReadFromNBT(NBTTagCompound nbt, CallbackInfo ci) {
        this.superchunk$invalidateCaches();
    }

    @Inject(method = "getBoolean", at = @At("HEAD"), cancellable = true)
    private void superchunk$getBooleanFast(String name, CallbackInfoReturnable<Boolean> cir) {
        if (name == null) {
            return;
        }
        Boolean cached = this.superchunk$boolCache.get(name);
        if (cached != null) {
            cir.setReturnValue(cached);
        }
    }

    @Inject(method = "getBoolean", at = @At("RETURN"))
    private void superchunk$cacheBoolean(String name, CallbackInfoReturnable<Boolean> cir) {
        if (name != null) {
            this.superchunk$boolCache.put(name, cir.getReturnValue());
        }
    }

    @Inject(method = "getInt", at = @At("HEAD"), cancellable = true)
    private void superchunk$getIntFast(String name, CallbackInfoReturnable<Integer> cir) {
        if (name == null) {
            return;
        }
        Integer cached = this.superchunk$intCache.get(name);
        if (cached != null) {
            cir.setReturnValue(cached);
        }
    }

    @Inject(method = "getInt", at = @At("RETURN"))
    private void superchunk$cacheInt(String name, CallbackInfoReturnable<Integer> cir) {
        if (name != null) {
            this.superchunk$intCache.put(name, cir.getReturnValue());
        }
    }

    @Inject(method = "getString", at = @At("HEAD"), cancellable = true)
    private void superchunk$getStringFast(String name, CallbackInfoReturnable<String> cir) {
        if (name == null) {
            return;
        }
        String cached = this.superchunk$strCache.get(name);
        if (cached != null) {
            cir.setReturnValue(cached);
        }
    }

    @Inject(method = "getString", at = @At("RETURN"))
    private void superchunk$cacheString(String name, CallbackInfoReturnable<String> cir) {
        String val = cir.getReturnValue();
        if (name != null && val != null) {
            this.superchunk$strCache.put(name, val);
        }
    }

    @Inject(method = "hasRule", at = @At("HEAD"), cancellable = true)
    private void superchunk$hasRuleFast(String name, CallbackInfoReturnable<Boolean> cir) {
        if (name == null) {
            return;
        }
        Boolean cached = this.superchunk$hasCache.get(name);
        if (cached != null) {
            cir.setReturnValue(cached);
        }
    }

    @Inject(method = "hasRule", at = @At("RETURN"))
    private void superchunk$cacheHasRule(String name, CallbackInfoReturnable<Boolean> cir) {
        if (name != null) {
            this.superchunk$hasCache.put(name, cir.getReturnValue());
        }
    }
}
