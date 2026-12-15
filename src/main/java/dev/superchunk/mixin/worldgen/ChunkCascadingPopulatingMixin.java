package dev.superchunk.mixin.worldgen;

import dev.superchunk.worldgen.CascadingPopulatingState;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.Chunk;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Replaces Forge's single static {@code Chunk.populating} field with
 * thread-local tracking ({@link CascadingPopulatingState}) so parallel
 * {@code ChunkSystem} populate workers do not trigger false-positive
 * FML cascading worldgen WARN spam against each other (q-superchunk-port-0313).
 *
 * <p>Uses dual-name targets ({@code populate} / {@code func_186034_a}) with
 * {@code remap = false, require = 0}: {@code populating} and
 * {@code logCascadingWorldGeneration} are Forge-added and keep their names
 * in both MCP and SRG environments.
 */
@Mixin(Chunk.class)
public abstract class ChunkCascadingPopulatingMixin {

    @Redirect(
            method = {
                    "populate(Lnet/minecraft/world/gen/IChunkGenerator;)V",
                    "func_186034_a(Lnet/minecraft/world/gen/IChunkGenerator;)V"
            },
            at = @At(
                    value = "FIELD",
                    target = "Lnet/minecraft/world/chunk/Chunk;populating:Lnet/minecraft/util/math/ChunkPos;",
                    opcode = Opcodes.GETSTATIC
            ),
            remap = false,
            require = 0
    )
    private ChunkPos superchunk$getPopulating() {
        return CascadingPopulatingState.get();
    }

    @Redirect(
            method = {
                    "populate(Lnet/minecraft/world/gen/IChunkGenerator;)V",
                    "func_186034_a(Lnet/minecraft/world/gen/IChunkGenerator;)V"
            },
            at = @At(
                    value = "FIELD",
                    target = "Lnet/minecraft/world/chunk/Chunk;populating:Lnet/minecraft/util/math/ChunkPos;",
                    opcode = Opcodes.PUTSTATIC
            ),
            remap = false,
            require = 0
    )
    private void superchunk$setPopulating(ChunkPos pos) {
        CascadingPopulatingState.set(pos);
    }

    @Redirect(
            method = "logCascadingWorldGeneration()V",
            at = @At(
                    value = "FIELD",
                    target = "Lnet/minecraft/world/chunk/Chunk;populating:Lnet/minecraft/util/math/ChunkPos;",
                    opcode = Opcodes.GETSTATIC
            ),
            remap = false,
            require = 0
    )
    private ChunkPos superchunk$getPopulatingForLog() {
        return CascadingPopulatingState.get();
    }
}
