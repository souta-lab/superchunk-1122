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
 * <p>Resolution (q-superchunk-port-0277, status separation): the feared
 * duplicate send cannot occur in 1.12.2. The no-tick loader only loads and
 * force-keeps chunks; it never sends chunk data (there is no loader
 * sent-set to reconcile against), and {@code sendToPlayers} on a
 * PlayerChunkMapEntry is the single send point, reached only for chunks a
 * player entry watches, which no-tick-only chunks by definition are not.
 * The Sending status is therefore vanilla's own entry path, and this gate
 * is non-cancelling permanently, not as a placeholder: cancelling here
 * would break the only delivery path. The handler is kept as the named
 * seat in case a future sending path is ever added to the loader, at
 * which point the loader's sent-set belongs in this check.
 */
@Pseudo
@Mixin(PlayerChunkMapEntry.class)
public abstract class MixinServerBlockTicking {

    // PlayerChunkMapEntry.sendToPlayers() returns boolean in 1.12.2, so the
    // handler takes CallbackInfoReturnable<Boolean> (not CallbackInfo).
    @Inject(method = "sendToPlayers", at = @At("HEAD"), cancellable = true)
    private void superchunk$preventDuplicateChunkSending(CallbackInfoReturnable<Boolean> cir) {
        if (!Config.ensureChunkCorrectness) {
            // See class Javadoc (q-0277 resolution): the loader never sends,
            // so there is no duplicate to suppress; do NOT ci.cancel() here.
        }
    }
}
