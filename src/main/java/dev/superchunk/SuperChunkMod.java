package dev.superchunk;

import dev.superchunk.clientlink.ClientLinkNetwork;
import dev.superchunk.config.SuperChunkConfig;
import dev.superchunk.gpu.NetherEndGpuTerrain;
import dev.superchunk.gpu.OverworldGpuTerrain;
import dev.superchunk.gpu.VkComputeBackend;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerAboutToStartEvent;
import net.minecraftforge.fml.common.event.FMLServerStoppingEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Path;

/**
 * SuperChunk 1.12.2 (Cleanroom) entry point.
 *
 * <p>Lighting is delegated to Pulsar (q-superchunk-port-0239, decided
 * 2026-12-13): SuperChunk ships no lighting engine of its own, and Pulsar
 * is a hard FML dependency ({@code required-after:pulsar}) — without
 * Pulsar installed, SuperChunk itself does not load.
 */
@Mod(
        modid = SuperChunkMod.MOD_ID,
        name = SuperChunkMod.MOD_NAME,
        version = SuperChunkMod.VERSION,
        acceptableRemoteVersions = "*",
        dependencies = "required-after:pulsar"
)
public final class SuperChunkMod {

    public static final String MOD_ID = "superchunk";
    public static final String MOD_NAME = "SuperChunk 1.12.2";
    public static final String VERSION = "0.1.0-alpha.1";

    public static final Logger LOGGER = LogManager.getLogger("SuperChunk");

    private static volatile SuperChunkConfig config = SuperChunkConfig.defaults();

    public static SuperChunkConfig config() {
        return config;
    }

    @Mod.EventHandler
    public void onPreInit(FMLPreInitializationEvent event) {
        Path configPath = event.getModConfigurationDirectory().toPath().resolve("superchunk.properties");
        config = SuperChunkConfig.loadOrCreate(configPath);

        // Distribution cluster (dist.*): the Forge 1.12.2 SimpleNetworkWrapper holder for
        // the ClientLink hello/grant messages (upstream: RegisterPayloadHandlersEvent
        // listener in SuperChunk). Optional on both ends — a client without the SuperChunk
        // Client mod never sends hello and is sent to exactly as before.
        ClientLinkNetwork.register();

        // Pulsar is a hard dependency (required-after:pulsar), so it is
        // guaranteed to be loaded by the time preInit runs.
        LOGGER.info("Pulsar detected; lighting is handled by Pulsar (SuperChunk ships no lighting engine).");

        if (config.loggingVerbose()) {
            LOGGER.info("{} {} loaded (gpu.enabled={}, gpu.desiredFp={}, worldgen.threads={}, chunkio.async={})",
                    MOD_NAME, VERSION,
                    config.gpuConfig().enabled(),
                    config.gpuConfig().desiredFp().token(),
                    config.worldgenThreads(),
                    config.asyncChunkIo());
        }

        MinecraftForge.EVENT_BUS.register(this);
    }

    @Mod.EventHandler
    public void onServerAboutToStart(FMLServerAboutToStartEvent event) {
        if (config.gpuConfig().enabled()) {
            VkComputeBackend.init(config.gpuConfig());
            if (VkComputeBackend.isAvailable()) {
                LOGGER.info("SuperChunk Vulkan GPU backend ready: {} (fp64={})",
                        VkComputeBackend.deviceName(),
                        VkComputeBackend.isFp64());
            } else {
                LOGGER.warn("SuperChunk GPU offload requested but no compatible Vulkan device is available; falling back to CPU.");
            }
        }
    }

    @SubscribeEvent
    public void onWorldUnload(WorldEvent.Unload event) {
        OverworldGpuTerrain.unload(event.getWorld());
        NetherEndGpuTerrain.unload(event.getWorld());
    }

    @Mod.EventHandler
    public void onServerStopping(FMLServerStoppingEvent event) {
        OverworldGpuTerrain.shutdown();
        NetherEndGpuTerrain.shutdown();
        VkComputeBackend.shutdown();
    }
}
