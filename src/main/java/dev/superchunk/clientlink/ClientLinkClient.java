package dev.superchunk.clientlink;

import net.minecraft.client.Minecraft;
import net.minecraft.client.network.NetHandlerPlayClient;

/** Client-only types; loaded only when {@link ClientLinkBridge#sendHello} is called, which only a client does. */
final class ClientLinkClient {
    private ClientLinkClient() {
    }

    static boolean sendHello(int protocol, int maxChunksPerTick, int flags) {
        // PORT-NOTE: 1.21 checks hasChannel(Hello.TYPE) before sending; Forge 1.12.2's
        // SimpleNetworkWrapper has no channel-presence query on the client connection, and
        // the channel is registered by this mod on both sides, so a live connection is the
        // check. A server without SuperChunk simply has no receiver for the discriminator.
        NetHandlerPlayClient connection = Minecraft.getMinecraft().getConnection();
        if (connection == null) {
            return false;
        }
        ClientLinkNetwork.CHANNEL.sendToServer(new ClientLinkPayloads.Hello(protocol, maxChunksPerTick, flags));
        return true;
    }
}
