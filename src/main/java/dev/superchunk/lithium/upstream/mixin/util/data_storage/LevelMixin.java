package dev.superchunk.lithium.upstream.mixin.util.data_storage;

import dev.superchunk.lithium.upstream.common.world.LithiumData;
import net.minecraft.world.World;
import net.minecraft.world.storage.ISaveHandler;
import net.minecraft.world.storage.WorldInfo;
import net.minecraft.profiler.Profiler;
import net.minecraft.world.WorldProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(World.class)
public class LevelMixin implements LithiumData {

    @Unique
    private Data storage;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void initLithiumData(ISaveHandler saveHandlerIn, WorldInfo info, WorldProvider providerIn, Profiler profilerIn, boolean client, CallbackInfo ci) {
        this.storage = new Data();
    }

    @Override
    public Data lithium$getData() {
        return this.storage;
    }
}
