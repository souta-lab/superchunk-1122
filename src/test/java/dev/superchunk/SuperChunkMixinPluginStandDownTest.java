package dev.superchunk;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the per-feature overlap stand-down policy in {@link SuperChunkMixinPlugin}:
 * when another optimization mod is detected, ONLY overlapping mixins stand down,
 * while non-overlapping mixins in the same cluster stay enabled.
 */
class SuperChunkMixinPluginStandDownTest {

    private static SuperChunkMixinPlugin pluginWith(String... trueFlags) throws Exception {
        SuperChunkMixinPlugin plugin = new SuperChunkMixinPlugin();
        for (String flag : trueFlags) {
            Field f = SuperChunkMixinPlugin.class.getDeclaredField(flag);
            f.setAccessible(true);
            f.setBoolean(plugin, true);
        }
        return plugin;
    }

    @Test
    void universalTweaksStandsDownOnlyOverlappingFeatures() throws Exception {
        SuperChunkMixinPlugin plugin = pluginWith("hasUniversalTweaks");

        // Overlapping with UTChunkSavingMixin (AnvilChunkLoader) & UTChunkGenLimitMixin (PlayerChunkMap.tick):
        assertFalse(plugin.shouldApplyMixin("net.minecraft.world.chunk.storage.AnvilChunkLoader",
                "dev.superchunk.mixin.chunkio.AnvilChunkLoaderMixin"));
        assertFalse(plugin.shouldApplyMixin("net.minecraft.world.chunk.storage.AnvilChunkLoader",
                "dev.superchunk.mixin.chunkio.AnvilChunkLoaderReadMixin"));
        assertFalse(plugin.shouldApplyMixin("net.minecraft.world.chunk.storage.AnvilChunkLoader",
                "dev.superchunk.mixin.chunkio.AnvilChunkLoaderWriteMixin"));
        assertFalse(plugin.shouldApplyMixin("net.minecraft.world.chunk.storage.AnvilChunkLoader",
                "dev.superchunk.mixin.threading.AnvilChunkLoaderAsyncCatcherMixin"));
        assertFalse(plugin.shouldApplyMixin("net.minecraft.server.management.PlayerChunkMap",
                "dev.superchunk.mixin.dist.MixinPlayerChunkMapFullSpeed"));
        // Overlapping with UTSeaLevelBiomeMixin (Biome.generateBiomeTerrain) & UTFlatBedrockMixin (ChunkPrimer.setBlockState):
        assertFalse(plugin.shouldApplyMixin("net.minecraft.world.biome.Biome",
                "dev.superchunk.mixin.worldgen.MixinSurfaceGradientRandom"));
        assertFalse(plugin.shouldApplyMixin("net.minecraft.world.gen.ChunkGeneratorOverworld",
                "dev.superchunk.mixin.worldgen.MixinSurfaceSystemFast"));

        // Non-overlapping chunkio / threading / dist mixins MUST stay enabled:
        assertTrue(plugin.shouldApplyMixin("net.minecraft.world.chunk.storage.RegionFile",
                "dev.superchunk.mixin.chunkio.RegionFileMixin"));
        assertTrue(plugin.shouldApplyMixin("net.minecraft.world.chunk.BlockStateContainer",
                "dev.superchunk.mixin.chunkio.BlockStateContainerResizeMixin"));
        assertTrue(plugin.shouldApplyMixin("net.minecraft.world.chunk.storage.ExtendedBlockStorage",
                "dev.superchunk.mixin.chunkio.ExtendedBlockStorageRecountMixin"));
        assertTrue(plugin.shouldApplyMixin("net.minecraft.server.MinecraftServer",
                "dev.superchunk.mixin.threading.MinecraftServerAsyncCatcherMixin"));
        assertTrue(plugin.shouldApplyMixin("net.minecraft.world.gen.ChunkProviderServer",
                "dev.superchunk.mixin.threading.ChunkProviderServerAsyncCatcherMixin"));
        assertTrue(plugin.shouldApplyMixin("net.minecraft.server.management.PlayerChunkMap",
                "dev.superchunk.mixin.dist.MixinPlayerChunkMapPredictiveGen"));
        // LatencyMetrics is gated by its own opt-in config flag, NOT by UniversalTweaks:
        assertTrue(plugin.shouldApplyMixin("net.minecraft.server.management.PlayerChunkMap",
                "dev.superchunk.mixin.dist.MixinPlayerChunkMapLatencyMetrics")
                == dev.superchunk.config.PlayerLatency.LATENCY_METRICS);
        assertTrue(plugin.shouldApplyMixin("net.minecraft.server.management.PlayerChunkMap",
                "dev.superchunk.mixin.dist.clientlink.MixinPlayerChunkMapClientLink"));
    }

    @Test
    void loliAsmDoesNotStandDownNonOverlappingLithiumClusters() throws Exception {
        SuperChunkMixinPlugin plugin = pluginWith("hasLoliASM");

        assertTrue(plugin.shouldApplyMixin("net.minecraft.block.Block",
                "dev.superchunk.mixin.lithium.BlockCollisionShapeMixin"));
        assertTrue(plugin.shouldApplyMixin("net.minecraft.tileentity.TileEntityHopper",
                "dev.superchunk.mixin.lithium.hopper.HopperBlockEntityMixin"));
        assertTrue(plugin.shouldApplyMixin("net.minecraft.tileentity.TileEntity",
                "dev.superchunk.mixin.lithium.blockentityticking.support_cache.BlockEntityMixin"));
        assertTrue(plugin.shouldApplyMixin("net.minecraft.world.World",
                "dev.superchunk.mixin.lithium.collisions.intersection.LevelMixin"));
        assertTrue(plugin.shouldApplyMixin("net.minecraft.item.ItemStack",
                "dev.superchunk.lithium.mixin.util.item_component_and_count_tracking.ItemStackMixin"));
        assertTrue(plugin.shouldApplyMixin("net.minecraft.world.biome.Biome",
                "dev.superchunk.mixin.worldgen.MixinSurfaceGradientRandom"));
        assertTrue(plugin.shouldApplyMixin("net.minecraft.world.gen.ChunkGeneratorOverworld",
                "dev.superchunk.mixin.worldgen.MixinSurfaceSystemFast"));
    }

    @Test
    void pulsarAndRivalLightingStandDownOnlyOverlappingLightingMixins() throws Exception {
        SuperChunkMixinPlugin pulsarOnly = pluginWith("hasPulsar");
        assertFalse(pulsarOnly.shouldApplyMixin("net.minecraft.world.chunk.Chunk",
                "dev.superchunk.worldgen.details.heightmap.MixinHeightmapPrimeFast"));
        assertTrue(pulsarOnly.shouldApplyMixin("net.minecraft.world.chunk.Chunk",
                "dev.superchunk.mixin.worldgen.ChunkFastBuilderMixin"));

        SuperChunkMixinPlugin rival = pluginWith("hasPulsar", "hasRivalLightingEngine");
        assertFalse(rival.shouldApplyMixin("net.minecraft.world.chunk.Chunk",
                "dev.superchunk.mixin.worldgen.ChunkFastBuilderMixin"));
        assertFalse(rival.shouldApplyMixin("net.minecraft.world.chunk.Chunk",
                "dev.superchunk.worldgen.details.heightmap.MixinHeightmapPrimeFast"));
    }
}
