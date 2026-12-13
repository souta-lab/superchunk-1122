package dev.superchunk.clientlink;

import net.minecraftforge.fml.common.network.NetworkRegistry;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;
import net.minecraftforge.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import net.minecraftforge.fml.relauncher.Side;

/**
 * The Forge 1.12.2 network holder for the client link — the SimpleNetworkWrapper analogue of
 * upstream's {@code RegisterPayloadHandlersEvent} registration in {@code SuperChunk} /
 * {@code ClientLinkPayloads.register}.
 *
 * <p>// PORT-NOTE: the 1.12.2 tree had no network channel at all, so this minimal holder is
 * new (the task permits a minimal SimpleNetworkWrapper holder in the tree's style). Registered
 * once from {@code SuperChunkMod.onPreInit}. Discriminators: 0 = Hello (play to server),
 * 1 = Grant (play to client), matching ClientLinkPayloads.
 */
public final class ClientLinkNetwork {
    public static final String CHANNEL_NAME = "superchunk:clientlink";

    public static final SimpleNetworkWrapper CHANNEL =
            NetworkRegistry.INSTANCE.newSimpleChannel(CHANNEL_NAME);

    private static boolean registered;

    private ClientLinkNetwork() {
    }

    public static synchronized void register() {
        if (registered) {
            return;
        }
        registered = true;
        CHANNEL.registerMessage(ServerHelloHandler.class, ClientLinkPayloads.Hello.class, 0, Side.SERVER);
        CHANNEL.registerMessage(ClientGrantHandler.class, ClientLinkPayloads.Grant.class, 1, Side.CLIENT);
    }

    /** Server side: a linked client's hello. Mirrors upstream ClientLink.onHello's entry. */
    public static final class ServerHelloHandler implements IMessageHandler<ClientLinkPayloads.Hello, IMessage> {
        @Override
        public IMessage onMessage(ClientLinkPayloads.Hello message, MessageContext ctx) {
            // Netty thread -> server thread, as upstream's IPayloadContext handling.
            ctx.getServerHandler().player.world.getMinecraftServer().addScheduledTask(
                    () -> ClientLink.onHello(message, ctx.getServerHandler().player));
            return null;
        }
    }

    /** Client side: the server's grant. Mirrors upstream's playToClient lambda. */
    public static final class ClientGrantHandler implements IMessageHandler<ClientLinkPayloads.Grant, IMessage> {
        @Override
        public IMessage onMessage(ClientLinkPayloads.Grant message, MessageContext ctx) {
            ClientLinkBridge.onGrant(message.protocol(), message.chunksPerTick(),
                    message.maxInFlightChunks(), message.flags());
            return null;
        }
    }
}
