package dev.superchunk.mixin.worldgen;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.superchunk.worldgen.IcePass;
import net.minecraft.world.World;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import net.minecraft.world.gen.IChunkGenerator;
import net.minecraftforge.event.terraingen.PopulateChunkEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Random;

/**
 * Chunk-direct ICE/snow pass (q-superchunk-port-0320, design pi-out-cand3.md).
 *
 * <p>{@code ChunkGeneratorOverworld.populate} ends with the ICE pass: a
 * {@code TerrainGen.populate(..., EventType.ICE)} call (the 5th
 * {@code TerrainGen.populate} invoke in the method, ordinal 4, after LAKE,
 * LAVA, DUNGEON and ANIMALS) whose {@code true} result gates a 256-column
 * loop with zero {@code Random} consumption. This mixin wraps that call:
 * the original operation fires the Forge event exactly once, and only when
 * it allowed the pass and {@link IcePass} does not stand down does the fast
 * loop replace vanilla's — signalled by returning {@code false}, which
 * skips the vanilla loop body exactly as an event denial would, except the
 * event has already run. Any stand-down returns the original result, so
 * the vanilla loop runs unchanged.
 *
 * <p>MCP names in the RFG dev environment, SRG names
 * ({@code populate(II)V} = {@code func_185931_b(II)V}, verified against the
 * MCP stable 39 joined.srg, cf. {@code ChunkDecorationFrameMixin}) in the
 * Cleanroom production environment. {@code TerrainGen} is a Forge class and
 * is not SRG-renamed. {@code require = 1}: if the call site moves, fail
 * loudly in dev instead of silently losing the anchor.
 */
@Mixin(ChunkGeneratorOverworld.class)
public abstract class ChunkGeneratorOverworldIceMixin {

    @WrapOperation(method = {"populate(II)V", "func_185931_b(II)V"},
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraftforge/event/terraingen/TerrainGen;populate(Lnet/minecraft/world/gen/IChunkGenerator;Lnet/minecraft/world/World;Ljava/util/Random;IIZLnet/minecraftforge/event/terraingen/PopulateChunkEvent$Populate$EventType;)Z",
                    ordinal = 4),
            remap = false, require = 1)
    private boolean superchunk$icePass(IChunkGenerator generator, World world, Random rand,
                                       int x, int z, boolean flag,
                                       PopulateChunkEvent.Populate.EventType type,
                                       Operation<Boolean> original) {
        boolean allowed = original.call(generator, world, rand, x, z, flag, type);
        if (!allowed) {
            return false;
        }
        if (generator.getClass() != ChunkGeneratorOverworld.class
                || !IcePass.applicable(world)
                || !IcePass.generate(world, x, z)) {
            return true;
        }
        return false;
    }
}
