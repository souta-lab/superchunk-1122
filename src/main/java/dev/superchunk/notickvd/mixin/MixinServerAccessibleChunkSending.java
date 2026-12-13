package dev.superchunk.notickvd.mixin;

import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.gen.PlayerChunkMap.PlayerChunkMapEntry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 1.12.2 transcription of upstream
 * {@code notickvd.mixin.MixinServerAccessibleChunkSending}.
 *
 * <p>Upstream targeted C2ME's vendored chunk-system status class
 * {@code ServerAccessibleChunkSending}: it rewrote the status's neighbour
 * dependencies to require the LIGHT stage in all 8 directions, suppressed
 * ghost mushrooms during post-processing, and overwrote {@code upgradeToThis}
 * to send the chunk to players once post-processing finished. None of that
 * machinery exists in 1.12.2: there are no chunk statuses, no proto/full
 * chunk split, and chunk sending is {@code PlayerChunkMapEntry.sendToPlayers}.
 *
 * <p>TODO(1122): the whole status-pipeline half of the upstream file has no
 * 1.12.2 counterpart:
 * <ul>
 *   <li>neighbour LIGHT dependencies - 1.12.2 lighting is computed inside
 *       Chunk generation/populate on the (single) loaded chunk, so there is
 *       no stage graph to widen.</li>
 *   <li>ghost-mushroom suppression - upstream unpacked post-processing short
 *       lists from a ProtoChunk. 1.12.2 Chunk generation runs post-processing
 *       inside the generator (see ChunkProviderServerMixin's populate path);
 *       the remove-mushroom pass would need a Chunk.populate hook, which is
 *       deliberately not invented here.</li>
 *   <li>send-on-accessible - retained below as the sendToPlayers hook shape:
 *       when the no-tick loader finishes a chunk (PlayerNoTickLoader queues
 *       provideChunk on the server thread), the entry's sendToPlayers is the
 *       point that delivers it. The upstream post-processing-future wait has
 *       no 1.12.2 equivalent (populate is synchronous on the server thread).</li>
 * </ul>
 */
@Mixin(PlayerChunkMapEntry.class)
public abstract class MixinServerAccessibleChunkSending {

    /**
     * Retained upstream shape: the 8-neighbour dependency offsets, packed as
     * chunk-pos longs. Inert in 1.12.2 (no status graph consumes it).
     */
    @Unique
    private static long[] superchunk$neighbourDeps;

    @Inject(method = "<clinit>", at = @At("RETURN"))
    private static void superchunk$onCLInit(CallbackInfo ci) {
        // TODO(1122): upstream built KeyStatusPair deps against the LIGHT
        // status here; see class Javadoc. Offsets kept for shape parity.
        superchunk$neighbourDeps = new long[]{
                ChunkPos.asLong(-1, -1),
                ChunkPos.asLong(-1, 0),
                ChunkPos.asLong(-1, 1),
                ChunkPos.asLong(0, -1),
                ChunkPos.asLong(0, 1),
                ChunkPos.asLong(1, -1),
                ChunkPos.asLong(1, 0),
                ChunkPos.asLong(1, 1),
        };
    }
}
