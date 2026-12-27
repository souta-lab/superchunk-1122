package dev.superchunk.client;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.notickvd.common.ServerExtNetworking;
import net.minecraft.client.Minecraft;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.network.FMLNetworkEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

/**
 * 1.12.2 transcription of upstream {@code dev.superchunk.client.ExtendedRenderDistance},
 * the client half of the extended-render-distance capability
 * ({@code client.maxRenderDistance} in {@code superchunk.properties}).
 *
 * <p>Adaptations from the 1.21 NeoForge original:
 * <ul>
 *   <li>NeoForge's {@code ClientPlayerNetworkEvent.LoggingIn} becomes Forge
 *       1.12.2's {@link FMLNetworkEvent.ClientConnectedToServerEvent}.</li>
 *   <li>{@code Minecraft.options.renderDistance().get()} becomes the 1.12.2
 *       {@code GameSettings.renderDistanceSetting} field.</li>
 *   <li>The NeoForge {@code PacketDistributor} send becomes the Forge
 *       SimpleNetworkWrapper send in {@link ServerExtNetworking}.</li>
 *   <li>Options slider cap (peripheral wiring pass): upstream widened the
 *       render-distance option's cap via a separate options mixin
 *       ({@code IntRange} cap 32). 1.12.2's {@code GameSettings} constructor
 *       sets {@code Options.RENDER_DISTANCE}'s value max to 32 (64-bit) and
 *       nothing else ever raises it, so {@link #init()} raises it to
 *       {@link #maxRenderDistance()} directly through the public
 *       {@code setValueMax} instead of a mixin.</li>
 *   <li>Note (1.12.2): upstream checked channel presence on the connection
 *       before sending. Forge 1.12.2 SimpleNetworkWrapper has no equivalent
 *       query on the client handler here, so the send is attempted and
 *       failures fall through to vanilla view distance (logged).</li>
 * </ul>
 *
 * <p>Ticking stays at vanilla behaviour - the extra ring is addressed by the
 * server-side no-tick loader once the override is consumed (see the
 * Note (1.12.2) on per-player radius in
 * {@code notickvd/mixin/ext_render_distance/MixinServerPlayNetworkHandler}:
 * the sticky override is recorded there, but per-player sending radius does
 * not exist in the 1.12.2 sending path, so the override is not consumed yet).
 */
public final class ExtendedRenderDistance {

    /** Hard sanity ceiling: client chunk storage grows O(r^2). */
    private static final int MAX_CAP = 512;

    private ExtendedRenderDistance() {
    }

    /** Configured slider cap from {@code client.maxRenderDistance}; 32 (vanilla) on any parse failure. */
    public static int maxRenderDistance() {
        int parsed;
        try {
            parsed = SuperChunkMod.config().clientMaxRenderDistance();
        } catch (Throwable ignored) {
            return 32;
        }
        return Math.max(32, Math.min(parsed, MAX_CAP));
    }

    /** Called from the mod entry point, client dist only. */
    public static void init() {
        // Widen the render distance slider cap beyond vanilla's 32 so the
        // configured maximum can actually be selected in the GUI (see the
        // class Javadoc). Runs in preInit, after GameSettings construction,
        // and nothing resets the value afterwards.
        net.minecraft.client.settings.GameSettings.Options.RENDER_DISTANCE
                .setValueMax((float) maxRenderDistance());
        MinecraftForge.EVENT_BUS.register(new ExtendedRenderDistance());
    }

    @SubscribeEvent
    public void onConnectedToServer(FMLNetworkEvent.ClientConnectedToServerEvent event) {
        try {
            int desired = Minecraft.getMinecraft().gameSettings.renderDistanceChunks;
            if (desired > 32) {
                ServerExtNetworking.sendToServer(desired);
                SuperChunkMod.LOGGER.info(
                        "[SuperChunk] requested extended render distance {} from the server (ext render distance).",
                        desired);
            }
        } catch (Throwable t) {
            // Never let a view-distance nicety break login.
            SuperChunkMod.LOGGER.warn("[SuperChunk] extended render distance request failed - vanilla view distance in effect.", t);
        }
    }
}
