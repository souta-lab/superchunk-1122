package dev.superchunk.notickvd.common;

import io.netty.buffer.ByteBuf;
import net.minecraftforge.fml.common.network.ByteBufUtils;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;
import net.minecraftforge.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import net.minecraftforge.fml.relauncher.Side;

/**
 * 1.12.2 transcription of upstream {@code notickvd.common.ServerExtNetworking}.
 *
 * <p>Upstream registered Fabric/NeoForge payload handlers for the
 * {@code c2me:ext_render_distance_v1} channel and applied the requested
 * render distance to whichever packet listener (play or configuration)
 * carried it, via {@link IRenderDistanceOverride}. The 1.12.2 analogue is a
 * Forge {@link SimpleNetworkWrapper} channel: the configuration phase does
 * not exist in 1.12.2, so payloads only ever arrive on the play handler
 * ({@code NetHandlerPlayServer}, made an {@code IRenderDistanceOverride} by
 * {@code mixin.ext_render_distance.MixinServerPlayNetworkHandler}).
 *
 * <p>Note (1.12.2): channel id. Forge 1.12.2 channel names are not the
 * {@code namespace:path} form and this protocol cannot interoperate with a
 * 1.21 client anyway; the id below is local to the 1.12.2 client/server pair
 * (see {@code dev.superchunk.client.ExtendedRenderDistance}).
 */
public final class ServerExtNetworking {

    public static final String CHANNEL_NAME = "superchunk_extvd";

    private static SimpleNetworkWrapper wrapper;
    private static int nextDiscriminator;

    private ServerExtNetworking() {
    }

    /** Client-to-server payload: the sticky render distance request. */
    public static final class ExtRenderDistance implements IMessage {

        public int renderDistance;

        public ExtRenderDistance() {
        }

        public ExtRenderDistance(int renderDistance) {
            this.renderDistance = renderDistance;
        }

        @Override
        public void fromBytes(ByteBuf buf) {
            this.renderDistance = ByteBufUtils.readVarInt(buf, 3);
        }

        @Override
        public void toBytes(ByteBuf buf) {
            ByteBufUtils.writeVarInt(buf, this.renderDistance, 3);
        }
    }

    // Public: SimpleNetworkWrapper.registerMessage(Class, ...) instantiates
    // the handler reflectively, so a private nested class crashes channel
    // registration with IllegalAccessException (found by the peripheral
    // wiring pass's first live run of NoTickVDInitializer.init()).
    public static final class ServerHandler implements IMessageHandler<ExtRenderDistance, IMessage> {

        @Override
        public IMessage onMessage(ExtRenderDistance message, MessageContext ctx) {
            if (ctx.getServerHandler() instanceof IRenderDistanceOverride override) {
                override.c2me_notickvd$setRenderDistance(message.renderDistance);
            }
            return null;
        }
    }

    /** Register the server side handler (called from NoTickVDInitializer). */
    public static synchronized void registerListeners() {
        if (wrapper == null) {
            wrapper = net.minecraftforge.fml.common.network.NetworkRegistry.INSTANCE.newSimpleChannel(CHANNEL_NAME);
            wrapper.registerMessage(ServerHandler.class, ExtRenderDistance.class,
                    nextDiscriminator++, Side.SERVER);
        }
    }

    /** Client side: ask the server for a sticky render distance override. */
    public static void sendToServer(int renderDistance) {
        if (wrapper == null) {
            registerListeners();
        }
        wrapper.sendToServer(new ExtRenderDistance(renderDistance));
    }
}
