package dev.superchunk.notickvd.mixin;

import dev.superchunk.notickvd.common.Config;
import net.minecraft.server.management.PlayerChunkMapEntry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 1.12.2 transcription of upstream {@code notickvd.mixin.MixinServerBlockTicking}.
 *
 * <p>Upstream was a {@code @Pseudo} mixin on C2ME's vendored
 * {@code ServerBlockTicking} status: it cancelled that status's duplicate
 * {@code sendChunkToPlayer} unless {@code ensureChunkCorrectness} was on
 * (the no-tick path had already sent the chunk). 1.12.2 has no such status
 * class; {@link PlayerChunkMapEntry#sendToPlayers()} is the single sending
 * point, so the duplicate-suppression gate is hung there instead.
 *
 * <p>TODO(1122): in 1.21 the cancel only suppressed the <em>second</em>
 * (block-ticking-stage) send, leaving the accessible-stage send intact. In
 * 1.12.2 sendToPlayers is the only send, so cancelling it unconditionally
 * when {@code ensureChunkCorrectness=false} would break delivery entirely.
 * The gate is therefore recorded here but must be reconciled with the
 * no-tick sending path (see MixinServerAccessibleChunkSending) at
 * integration time: the correct 1.12.2 form is "skip the vanilla
 * player-tracking send for chunks the no-tick loader already sent", which
 * needs the loader's sent-set, not a blanket cancel. Kept cancellable-ready
 * but currently non-cancelling on purpose.
 */
@Pseudo
@Mixin(PlayerChunkMapEntry.class)
public abstract class MixinServerBlockTicking {

    // PlayerChunkMapEntry.sendToPlayers() returns boolean in 1.12.2, so the
    // handler takes CallbackInfoReturnable<Boolean> (not CallbackInfo).
    @Inject(method = "sendToPlayers", at = @At("HEAD"), cancellable = true)
    private void superchunk$preventDuplicateChunkSending(CallbackInfoReturnable<Boolean> cir) {
        if (!Config.ensureChunkCorrectness) {
            // TODO(1122): see class Javadoc - do NOT ci.cancel() here until
            // the no-tick sending path is integrated; upstream cancelled its duplicate send at
            // this exact point in the pipeline.
        }
    }
}
