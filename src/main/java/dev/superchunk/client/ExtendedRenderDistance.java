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
 *   <li>TODO(1122): upstream also widened the render-distance option's
 *       slider cap via a separate options mixin ({@code IntRange} cap 32).
 *       1.12.2 GameSettings clamps renderDistanceSetting to 2..32 in its
 *       setter/GUI cycle, so values above 32 need that options-side widening
 *       (not part of the transcribed file set) before the slider can even
 *       hold them; until then this class only fires when the setting is
 *       already &gt; 32 by other means.</li>
 *   <li>TODO(1122): upstream checked channel presence on the connection
 *       before sending. Forge 1.12.2 SimpleNetworkWrapper has no equivalent
 *       query on the client handler here, so the send is attempted and
 *       failures fall through to vanilla view distance (logged).</li>
 * </ul>
 *
 * <p>Ticking stays at vanilla behaviour - the extra ring is addressed by the
 * server-side no-tick loader once the override is consumed (see the
 * ext_render_distance mixins' TODOs).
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
        MinecraftForge.EVENT_BUS.register(new ExtendedRenderDistance());
    }

    @SubscribeEvent
    public void onConnectedToServer(FMLNetworkEvent.ClientConnectedToServerEvent event) {
        try {
            int desired = Minecraft.getMinecraft().gameSettings.renderDistanceSetting;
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
