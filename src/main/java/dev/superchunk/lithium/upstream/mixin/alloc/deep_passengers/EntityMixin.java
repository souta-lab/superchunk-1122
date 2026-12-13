package dev.superchunk.lithium.upstream.mixin.alloc.deep_passengers;

import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * 1.12.2 適応: 1.21 の getIndirectPassengers / getSelfAndPassengers 等の
 * Stream 系メソッドは 1.12.2 に存在しないため、相当する
 * {@code getRecursivePassengers()} / {@code getRecursivePassengersByType(Class)}
 * を、passengers のコピー (Lists.newArrayList) と HashSet を経由せず
 * riddenByEntities を直接深さ優先に辿って書き換える。
 */
@Mixin(Entity.class)
public abstract class EntityMixin {

    @Shadow
    private List<Entity> riddenByEntities;

    /**
     * @author 2No2Name
     * @reason Avoid stream/set and copy allocations (1.12.2 adaptation)
     */
    @Overwrite
    public Collection<Entity> getRecursivePassengers() {
        if (this.riddenByEntities.isEmpty()) {
            return Collections.emptyList();
        }
        ArrayList<Entity> passengers = new ArrayList<>();
        this.addPassengersDeep(passengers);
        return passengers;
    }

    /**
     * @author 2No2Name
     * @reason Avoid stream/set and copy allocations (1.12.2 adaptation)
     */
    @Overwrite
    public <T extends Entity> Collection<T> getRecursivePassengersByType(Class<T> entityClass) {
        if (this.riddenByEntities.isEmpty()) {
            return Collections.emptyList();
        }
        ArrayList<T> passengers = new ArrayList<>();
        this.addPassengersDeepByType(passengers, entityClass);
        return passengers;
    }

    private void addPassengersDeep(ArrayList<Entity> passengers) {
        List<Entity> list = this.riddenByEntities;
        for (int i = 0, listSize = list.size(); i < listSize; i++) {
            Entity passenger = list.get(i);
            passengers.add(passenger);
            //noinspection ConstantConditions
            ((EntityMixin) (Object) passenger).addPassengersDeep(passengers);
        }
    }

    private <T extends Entity> void addPassengersDeepByType(ArrayList<T> passengers, Class<T> entityClass) {
        List<Entity> list = this.riddenByEntities;
        for (int i = 0, listSize = list.size(); i < listSize; i++) {
            Entity passenger = list.get(i);
            if (entityClass.isAssignableFrom(passenger.getClass())) {
                passengers.add(entityClass.cast(passenger));
            }
            //noinspection ConstantConditions
            ((EntityMixin) (Object) passenger).addPassengersDeepByType(passengers, entityClass);
        }
    }
}
