// Transcribed from: ~/workspace/superchunk-port/upstream-SuperChunk/src/main/java/dev/superchunk/mixin/MixinChunkGeneratorDecorationStepCache.java
// Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
package dev.superchunk.worldgen;

import net.minecraft.block.BlockStone;
import net.minecraft.init.Blocks;
import net.minecraft.world.World;
import net.minecraft.world.gen.ChunkGeneratorSettings;
import net.minecraft.world.gen.feature.WorldGenMinable;

/**
 * Memoisation of the per-decoration setup {@code BiomeDecorator.decorate} rebuilds from
 * scratch on every call (q-0243 Wave D transcription).
 *
 * <p>Upstream (1.21) mechanism: {@code applyBiomeDecoration} rebuilt the
 * structure-by-step map from the full structure registry for every decorated chunk; the
 * registry is frozen during generation, so the map is a pure function of the registry
 * instance and was cached keyed on registry identity, published as one volatile
 * {@code {key, value}} pair so key and value can never tear.
 *
 * <p>The 1.12.2 decoration path has no registry stream to cache, but
 * {@code BiomeDecorator.decorate(World, Random, Biome, BlockPos)} performs two equivalent
 * per-call rebuilds:
 * <ul>
 * <li>it parses the generator-options JSON into a fresh {@code ChunkGeneratorSettings}
 * ({@code Factory.jsonToFactory(...).build()}) on every decorated chunk, although the
 * options string is a pure function of the world info;</li>
 * <li>it allocates eleven fresh {@code WorldGenMinable} ore generators whose configuration
 * (block state + vein size) depends only on that settings object.</li>
 * </ul>
 * Both results are pure functions of their key, so they are memoised here the same way
 * upstream memoises its map: a single-entry volatile pair, key published atomically with
 * the value. A changed generator-options string (world reload / new world) is a different
 * key and misses naturally. The eleven ore generators are shared between calls afterwards:
 * {@code WorldGenMinable} holds only final configuration fields and {@code generate} works
 * purely on locals plus the caller-supplied {@code Random} (verified against the 1.12.2
 * sources), so sharing changes no output. The settings object is likewise only read by
 * vanilla's decoration code.
 *
 * <p>Disable with {@code -Dsuperchunk.worldgen.decorationStepCache=false} (this also turns
 * off the {@code BiomeDecorator} mixin that consumes this cache).
 */
public final class DecorationStepCache {

    public static final boolean ENABLED =
            !"false".equalsIgnoreCase(System.getProperty("superchunk.worldgen.decorationStepCache", "true"));

    /** The eleven ore generators vanilla's {@code BiomeDecorator.decorate} constructs per call. */
    public static final class OreGens {
        public final WorldGenMinable dirtGen;
        public final WorldGenMinable gravelOreGen;
        public final WorldGenMinable graniteGen;
        public final WorldGenMinable dioriteGen;
        public final WorldGenMinable andesiteGen;
        public final WorldGenMinable coalGen;
        public final WorldGenMinable ironGen;
        public final WorldGenMinable goldGen;
        public final WorldGenMinable redstoneGen;
        public final WorldGenMinable diamondGen;
        public final WorldGenMinable lapisGen;

        private OreGens(ChunkGeneratorSettings settings) {
            this.dirtGen = new WorldGenMinable(Blocks.DIRT.getDefaultState(), settings.dirtSize);
            this.gravelOreGen = new WorldGenMinable(Blocks.GRAVEL.getDefaultState(), settings.gravelSize);
            this.graniteGen = new WorldGenMinable(
                    Blocks.STONE.getDefaultState().withProperty(BlockStone.VARIANT, BlockStone.EnumType.GRANITE),
                    settings.graniteSize);
            this.dioriteGen = new WorldGenMinable(
                    Blocks.STONE.getDefaultState().withProperty(BlockStone.VARIANT, BlockStone.EnumType.DIORITE),
                    settings.dioriteSize);
            this.andesiteGen = new WorldGenMinable(
                    Blocks.STONE.getDefaultState().withProperty(BlockStone.VARIANT, BlockStone.EnumType.ANDESITE),
                    settings.andesiteSize);
            this.coalGen = new WorldGenMinable(Blocks.COAL_ORE.getDefaultState(), settings.coalSize);
            this.ironGen = new WorldGenMinable(Blocks.IRON_ORE.getDefaultState(), settings.ironSize);
            this.goldGen = new WorldGenMinable(Blocks.GOLD_ORE.getDefaultState(), settings.goldSize);
            this.redstoneGen = new WorldGenMinable(Blocks.REDSTONE_ORE.getDefaultState(), settings.redstoneSize);
            this.diamondGen = new WorldGenMinable(Blocks.DIAMOND_ORE.getDefaultState(), settings.diamondSize);
            this.lapisGen = new WorldGenMinable(Blocks.LAPIS_ORE.getDefaultState(), settings.lapisSize);
        }
    }

    /** {@code {optionsString, settings}}, published as one volatile store so the pair cannot tear. */
    private static volatile Object[] settingsEntry;
    /** {@code {settingsIdentity, oreGens}}, same single-volatile-pair publication. */
    private static volatile Object[] oreGensEntry;

    private DecorationStepCache() {
    }

    /**
     * The {@code ChunkGeneratorSettings} for the world's generator-options string, parsed at
     * most once per distinct string. This is exactly the object vanilla's
     * {@code Factory.jsonToFactory(options).build()} produces for that string.
     */
    public static ChunkGeneratorSettings settingsFor(World world) {
        String options = world.getWorldInfo().getGeneratorOptions();
        if (options == null) {
            options = "";
        }
        Object[] entry = settingsEntry;
        if (entry != null && options.equals(entry[0])) {
            return (ChunkGeneratorSettings) entry[1];
        }
        ChunkGeneratorSettings settings = ChunkGeneratorSettings.Factory.jsonToFactory(options).build();
        settingsEntry = new Object[] {options, settings};
        return settings;
    }

    /** The eleven ore generators for a settings object, constructed at most once per settings identity. */
    public static OreGens oreGensFor(ChunkGeneratorSettings settings) {
        Object[] entry = oreGensEntry;
        if (entry != null && entry[0] == settings) {
            return (OreGens) entry[1];
        }
        OreGens gens = new OreGens(settings);
        oreGensEntry = new Object[] {settings, gens};
        return gens;
    }
}
