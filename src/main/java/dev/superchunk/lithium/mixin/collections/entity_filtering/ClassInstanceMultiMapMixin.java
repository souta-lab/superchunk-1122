package dev.superchunk.lithium.mixin.collections.entity_filtering;

import net.minecraft.util.ClassInheritanceMultiMap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Patches {@link ClassInheritanceMultiMap} to improve performance when entities are being queried in the world.
 *
 * <p>1.12.2 adaptation: 1.21 の {@code ClassInstanceMultiMap#find(Class)} は
 * 1.12.2 に存在せず、相当するのは {@code getByClass(Class)} である。
 * バニラ版は毎回 {@code Iterators.filter} のビューを生成して要素ごとに
 * フィルタするが、内部リストは生成時に型ごとの包含関係で構築済みのため、
 * そのまま返してよい (include 済みのリスト自体を返す)。
 */
@Mixin(ClassInheritanceMultiMap.class)
public abstract class ClassInstanceMultiMapMixin<T> {

    @Shadow
    @Final
    private Map<Class<?>, List<T>> map;

    @Shadow
    protected abstract Class<?> initializeClassLookup(Class<?> clazz);

    /**
     * @author SuperChunk (Lithium)
     * @reason Only perform the slow filtering pass if a list doesn't exist for the type; otherwise reuse the cached list.
     */
    @Overwrite
    @SuppressWarnings("unchecked")
    public <S> Iterable<S> getByClass(Class<S> clazz) {
        List<T> list = this.map.get(this.initializeClassLookup(clazz));

        if (list == null) {
            return Collections.emptyList();
        }

        return (Iterable<S>) (Iterable<?>) list;
    }
}
