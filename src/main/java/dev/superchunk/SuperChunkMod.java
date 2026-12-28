package dev.superchunk;

import dev.superchunk.clientlink.ClientLinkNetwork;
import dev.superchunk.command.ScCommand;
import dev.superchunk.com.ishland.c2me.base.common.threadstate.ThreadStateWatchdog;
import dev.superchunk.config.SuperChunkConfig;
import dev.superchunk.diag.ChunkCensus;
import dev.superchunk.diag.GcAdvisory;
import dev.superchunk.diag.LogQuieter;
import dev.superchunk.gpu.NetherEndGpuTerrain;
import dev.superchunk.gpu.OverworldGpuTerrain;
import dev.superchunk.gpu.VkComputeBackend;
import dev.superchunk.pregen.PregenMemoryGate;
import dev.superchunk.scheduler.PopulatePoolRegistry;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerAboutToStartEvent;
import net.minecraftforge.fml.common.event.FMLServerStartingEvent;
import net.minecraftforge.fml.common.event.FMLServerStoppingEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Path;

/**
 * SuperChunk 1.12.2 (Cleanroom) entry point.
 *
 * <p>Lighting is layered on top of Pulsar (q-superchunk-port-0239 as
 * amended by q-superchunk-port-0262, decided 2026-12-13): Pulsar is the
 * base lighting engine and a hard FML dependency
 * ({@code required-after:pulsar}) — without Pulsar installed,
 * SuperChunk itself does not load — and SuperChunk ships no propagation
 * engine of its own. What it stacks on top of that base is feed- and
 * query-side only (the primer-to-storage ChunkFastBuilder and the
 * StateFlagCache-backed light hooks); see {@code SuperChunkMixinPlugin}.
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
    public static final String VERSION = "0.1.0-alpha.2";

    public static final Logger LOGGER = LogManager.getLogger("SuperChunk");

    @Mod.Instance(MOD_ID)
    public static SuperChunkMod INSTANCE;

    private static volatile SuperChunkConfig config = SuperChunkConfig.defaults();

    public static SuperChunkConfig config() {
        return config;
    }

    @Mod.EventHandler
    public void onPreInit(FMLPreInitializationEvent event) {
        Path configPath = event.getModConfigurationDirectory().toPath().resolve("superchunk.properties");
        config = SuperChunkConfig.loadOrCreate(configPath);
        // The shared executor substrate takes the loaded config as its
        // sizing authority before any subsystem asks for a pool.
        dev.superchunk.com.ishland.c2me.base.common.GlobalExecutors.init(config);

        // Distribution cluster (dist.*): the Forge 1.12.2 SimpleNetworkWrapper holder for
        // the ClientLink hello/grant messages (upstream: RegisterPayloadHandlersEvent
        // listener in SuperChunk). Optional on both ends — a client without the SuperChunk
        // Client mod never sends hello and is sent to exactly as before.
        ClientLinkNetwork.register();

        // Diag wiring, same order as upstream SuperChunk's constructor
        // (q-superchunk-port-0248): quiet the mod's own INFO logs first, then the
        // opt-in chunk census, then the one-time GC advisory. LogQuieter must run
        // after the config load above because verbose() reads logging.verbose.
        LogQuieter.install();
        ChunkCensus.start();
        GcAdvisory.setConfigDir(event.getModConfigurationDirectory().toPath());
        GcAdvisory.maybeAdvise();

        // Pulsar is a hard dependency (required-after:pulsar), so it is
        // guaranteed to be loaded by the time preInit runs.
        LOGGER.info("Pulsar detected; it is the base lighting engine and SuperChunk layers on top of it.");

        // PregenMemoryGate (q-superchunk-port-0248, transcribed from upstream's
        // Chunky mixin wiring): arm the heap-pressure gate and log one
        // status line. Upstream hooks Chunky's GenerationTask before its
        // semaphore acquire; 1.12.2 has no Chunky, so the gate is instead
        // consulted by TerrainPrefetchPool's generation entry points.
        PregenMemoryGate.init();

        if (config.loggingVerbose()) {
            LOGGER.info("{} {} loaded (gpu.enabled={}, gpu.desiredFp={}, worldgen.threads={}, chunkio.async={})",
                    MOD_NAME, VERSION,
                    config.gpuConfig().enabled(),
                    config.gpuConfig().desiredFp().token(),
                    config.worldgenThreads(),
                    config.asyncChunkIo());
        }

        ThreadStateWatchdog.start();
        MinecraftForge.EVENT_BUS.register(this);

        // No-Tick VD module entry (peripheral wiring pass): register the ext
        // render distance channel listeners. Upstream called this from its
        // Fabric ModInitializer; the 1.12.2 entry point is preInit here.
        dev.superchunk.notickvd.common.NoTickVDInitializer.init();

        // ForgeChunkManager tickets held by PlayerNoTickLoader are
        // session-scoped state (the loader rebuilds them per server run), so
        // any ticket Forge restores from a world save is released unclaimed.
        net.minecraftforge.common.ForgeChunkManager.setForcedChunkLoadingCallback(INSTANCE,
                (tickets, world) -> tickets.forEach(
                        net.minecraftforge.common.ForgeChunkManager::releaseTicket));

        // Client half of the extended render distance protocol (client dist
        // only; the class is never loaded on a dedicated server).
        if (event.getSide() == net.minecraftforge.fml.relauncher.Side.CLIENT) {
            dev.superchunk.client.ExtendedRenderDistance.init();
        }
    }

    /**
     * Registers {@code /sc} (q-superchunk-port-0248): the 1.12.2 CommandBase
     * equivalent of upstream's Brigadier {@code /c2me} tree
     * (C2MECommands.register, permission level 2). Also re-logs the
     * PregenMemoryGate status so each server start shows the gate is armed.
     */
    @Mod.EventHandler
    public void onServerStarting(FMLServerStartingEvent event) {
        event.registerServerCommand(new ScCommand());
        PregenMemoryGate.init();
    }

    @Mod.EventHandler
    public void onServerAboutToStart(FMLServerAboutToStartEvent event) {
        dev.superchunk.chunkio.PopulatedSaveGuardSupport.superchunk$markServerStopping(false);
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
    public void onWorldLoad(WorldEvent.Load event) {
        // q-superchunk-port-0521: K2 capture Probe 3, unconditional form.
        // Emit the k2cap config line at world load (once per JVM) instead of
        // only on the first off-thread loadEntities hit, so a zero-hit leg
        // still records the configuration its counters were measured under.
        if (event.getWorld() instanceof WorldServer) {
            SuperChunkDiag.logK2Config();
        }
        // q-superchunk-port-0315: GPU warmup. The first real batch dispatch
        // pays ~190ms of SPIR-V pipeline creation inside the measured prep
        // phase (lane sc-populate0314 census §2). World load precedes any
        // chunk-generation demand, so run one dummy batch here, off the
        // measured path. Overworld only; exact-class check lives inside.
        if (event.getWorld() instanceof WorldServer) {
            net.minecraft.world.gen.IChunkGenerator gen =
                    ((WorldServer) event.getWorld()).getChunkProvider().chunkGenerator;
            if (gen instanceof net.minecraft.world.gen.ChunkGeneratorOverworld) {
                OverworldGpuTerrain.warmupAsync(
                        (net.minecraft.world.gen.ChunkGeneratorOverworld) gen);
            }
        }
    }

    @SubscribeEvent
    public void onWorldUnload(WorldEvent.Unload event) {
        OverworldGpuTerrain.unload(event.getWorld());
        NetherEndGpuTerrain.unload(event.getWorld());
        // pop254 §6 #5: the per-provider populate pool belongs to this
        // world's lifetime; close it here instead of leaking its threads
        // for the rest of the JVM run.
        if (event.getWorld() instanceof WorldServer) {
            PopulatePoolRegistry.closeFor(((WorldServer) event.getWorld()).getChunkProvider());
        }
    }

    @Mod.EventHandler
    public void onServerStopping(FMLServerStoppingEvent event) {
        // q-superchunk-port-0583: signal strict save guard before
        // MinecraftServer.stopServer() calls saveAllWorlds(false) so
        // skipped chunks are drained instead of left unsaved on exit.
        dev.superchunk.chunkio.PopulatedSaveGuardSupport.superchunk$markServerStopping(true);
        // q-superchunk-port-0521: final K2 capture summary (all four
        // counters, incl. the total that per-event lines cannot reconstruct).
        SuperChunkDiag.logK2Summary();
        // q-superchunk-port-0675: final chunksystem summary at shutdown.
        // The census harness only snapshots `/sc diag` at Done, so the
        // populate counters accumulated by the shutdown save wave were
        // unrecoverable from logs (q-0667 blind spot). Log the same line
        // here; never let diagnostics break shutdown.
        try {
            SuperChunkDiag.logChunkSystemLine(
                    dev.superchunk.command.ScCommand.describeChunkSystem());
        } catch (Throwable t) {
            LOGGER.warn("chunksystem shutdown summary failed", t);
        }
        // pop254 §6 #5: backstop for any populate pool whose world unload
        // was not observed.
        PopulatePoolRegistry.closeAll();
        OverworldGpuTerrain.shutdown();
        NetherEndGpuTerrain.shutdown();
        VkComputeBackend.shutdown();
        dev.superchunk.com.ishland.c2me.base.common.GlobalExecutors.shutdownAll();
    }
}
