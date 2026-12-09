package dev.superchunk;

import dev.superchunk.config.SuperChunkConfig;
import dev.superchunk.gpu.OpenCLBackend;
import dev.superchunk.gpu.NetherEndGpuTerrain;
import dev.superchunk.gpu.OverworldGpuTerrain;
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
 */
@Mod(
        modid = SuperChunkMod.MOD_ID,
        name = SuperChunkMod.MOD_NAME,
        version = SuperChunkMod.VERSION,
        acceptableRemoteVersions = "*"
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
            OpenCLBackend.init(config.gpuConfig());
            if (OpenCLBackend.isAvailable()) {
                LOGGER.info("SuperChunk OpenCL GPU backend ready: {} (mode={})",
                        OpenCLBackend.getDevice().describe(),
                        OpenCLBackend.isFp32() ? "fp32" : "fp64");
            } else {
                LOGGER.warn("SuperChunk GPU offload requested but no compatible OpenCL device is available; falling back to CPU.");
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
        OpenCLBackend.shutdown();
    }
}
