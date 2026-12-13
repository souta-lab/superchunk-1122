package dev.superchunk.mixin.dist.clientlink;

import dev.superchunk.clientlink.ClientLink;
import dev.superchunk.clientlink.ClientLinkSender;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.management.PlayerChunkMapEntry;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * {@code dist.clientLink}: the send gate for linked players. Transcribed from the
 * beforeSend/afterSend hooks of upstream {@code MixinPlayerChunkSenderClientLink}.
 *
 * <p>// PORT-NOTE: upstream gated the whole per-player sendNextChunks call (cancellable
 * HEAD cancel) and accounted the batch at RETURN. In 1.12.2 the send event is
 * {@code PlayerChunkMapEntry.sendToPlayers()}, shared by every watching player, so the
 * gate is: if any linked watcher may not take another chunk right now, the whole entry
 * defers (returns false, exactly the vanilla "not sent yet" signal — the entry stays in
 * pendingSendToPlayers and is retried next tick). Non-linked watchers on a deferred entry
 * wait one tick longer; that is the price of the shared-entry shape and is documented
 * here rather than silently diverging. Accounting at RETURN mirrors upstream's
 * linkAfterSend via ClientLink.account.
 */
@Mixin(PlayerChunkMapEntry.class)
public abstract class MixinPlayerChunkMapEntryClientLink {

    @Shadow
    @Final
    private List<EntityPlayerMP> players;

    @Unique
    private long superchunk$linkSendStart;

    @Unique
    private int superchunk$linkSentToLinked;

    @Inject(method = "sendToPlayers", at = @At("HEAD"), cancellable = true, require = 0)
    private void superchunk$linkBeforeSend(CallbackInfoReturnable<Boolean> cir) {
        ClientLink.sawBeforeSend = true;
        this.superchunk$linkSentToLinked = 0;
        boolean anyLinked = false;
        for (EntityPlayerMP player : this.players) {
            if (player instanceof ClientLinkSender sender && sender.superchunk$linked()) {
                anyLinked = true;
                if (!sender.superchunk$canSendChunk()) {
                    cir.setReturnValue(false); // a linked watcher has enough in flight: defer this entry
                    return;
                }
            }
        }
        if (anyLinked) {
            this.superchunk$linkSendStart = System.nanoTime();
        }
    }

    @Inject(method = "sendToPlayers", at = @At("RETURN"), require = 0)
    private void superchunk$linkAfterSend(CallbackInfoReturnable<Boolean> cir) {
        ClientLink.sawAfterSend = true;
        if (!Boolean.TRUE.equals(cir.getReturnValue()) || this.superchunk$linkSendStart == 0L) {
            return;
        }
        int sent = 0;
        for (EntityPlayerMP player : this.players) {
            if (player instanceof ClientLinkSender sender && sender.superchunk$linked()) {
                sender.superchunk$noteChunkSent();
                sent++;
            }
        }
        this.superchunk$linkSentToLinked = sent;
        if (sent > 0) {
            PlayerChunkMapEntry self = (PlayerChunkMapEntry) (Object) this;
            ClientLink.account(self.getChunk() != null
                    ? ((net.minecraft.world.WorldServer) self.getChunk().getWorld()).getMinecraftServer()
                    : null, sent, System.nanoTime() - this.superchunk$linkSendStart);
        }
        this.superchunk$linkSendStart = 0L;
    }
}
