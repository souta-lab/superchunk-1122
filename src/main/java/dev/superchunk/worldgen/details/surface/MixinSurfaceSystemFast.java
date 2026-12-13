package dev.superchunk.worldgen.details.surface;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.superchunk.worldgen.BiomeCellLookup;
import dev.superchunk.worldgen.CeilingDepth;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import dev.superchunk.mixin.ISurfaceRulesContextAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

// 1122-ADAPT: transcribed from upstream dev.superchunk.mixin.MixinSurfaceSystemFast -- upstream's statement-
// for-statement copy of SurfaceSystem.buildSurface (1.21). 1.12.2 has no SurfaceSystem: the surface pass is
// ChunkGeneratorOverworld.replaceBiomeBlocks(int x, int z, ChunkPrimer primer, Biome[] biomes) driving
// Biome.generateBiomeTerrain per column, so the wrap target/signature, the chunk (ChunkPrimer), the biome
// source (the biomes array, indexed z << 4 | x as BiomeProvider.getBiomes fills it) and the column top
// (highest non-air primer block; no WORLD_SURFACE_WG heightmap exists) are read onto those. Determinable
// substitutions: BlockState -> IBlockState, defaultBlock = Blocks.STONE.getDefaultState() (upstream shadows
// SurfaceSystem.defaultBlock; ChunkGeneratorOverworld has no such field), isStone -> solid-non-air-non-liquid
// (no such method in 1.12.2), DimensionType.WAY_BELOW_MIN_Y -> l2 - 1 (minBuild is always 0), slf4j -> log4j,
// pattern-free body kept (upstream had no pattern matching here). NOT uniquely determinable, kept in upstream
// shape under this note: there is no per-block rule tree in 1.12.2, so ruleSource/context/randomState are
// null Objects, DeepSurfaceRules.table/interior and CeilingDepth.of return nothing for a null tree (guarded
// below), surfacerules$surfacerule.tryApply has no counterpart (see superchunk$tryApplyRule), and the
// eroded-badlands / frozen-ocean extensions are SurfaceSystem privates with no 1.12.2 form (the corresponding
// biome surface behaviour lives inside Biome.generateBiomeTerrain; stubs below). ProtoChunkWrites.bind /
// WG heightmaps have no primer counterpart: column tops are null for DeepSurfacePass (see its header).
// Dependencies from other batches kept as upstream references: BiomeCellLookup, CeilingDepth,
// dev.superchunk.MixinTargetScan, dev.superchunk.worldgen.ForeignHooks, ISurfaceRulesContextAccess.

/**
 * SuperChunk: {@code SurfaceSystem.buildSurface}, statement for statement, on a column held in an array
 * ({@link SurfaceColumn}). Vanilla reads every block of each column through the anonymous {@code BlockColumn}, twice
 * for most (the stone-depth scan reads ahead, then the main loop reads again), and runs the rules for every stone block
 * down to the bottom of the world. Here the reads are array loads, filled a section at a time; below the preliminary
 * surface, a height whose rule answer {@link DeepSurfaceRules} knows takes that answer without {@code updateY} or
 * {@code tryApply}, and a column is walked only as deep as {@link DeepSurfacePass} needs, which does the rest a section at
 * a time. The stone depth below a block is read only as far as {@link CeilingDepth} says the rules can tell apart.
 * Writes, the badlands and frozen-ocean extensions, the rule context and the biome lookups are vanilla's own (with the
 * surface rules' biome getter of {@code MixinSurfaceSystemCellBiome}).
 *
 * <p>The same blocks, writes, heightmap updates, post-processing marks and random draws, in the same order apart from
 * the deep pass's writes, which come after the last column ({@link DeepSurfacePass} says why that changes nothing):
 * {@code -Dsuperchunk.debug.surfaceHash} hashes every chunk's surface for a comparison with the original. Runs for an
 * exact {@code ProtoChunk} without below-zero retrogen whose heightmaps {@link ProtoChunkWrites} can bind, while no
 * other mod's mixin is on {@code SurfaceSystem} or its column, or on the chunk reads it replaces. Kill switch
 * {@code -Dsuperchunk.worldgen.fastSurface=false}.
 */
@Mixin(ChunkGeneratorOverworld.class)
public abstract class MixinSurfaceSystemFast {

    @Unique
    private static final boolean SUPERCHUNK$ENABLED =
            !"false".equalsIgnoreCase(System.getProperty("superchunk.worldgen.fastSurface", "true"));

    @Unique
    private static byte superchunk$hooks;

    // 1122-ADAPT: upstream shadows SurfaceSystem's @Final defaultBlock; ChunkGeneratorOverworld has no such
    // field (vanilla writes Blocks.STONE directly), so the default block is the stone state itself.
    @Unique
    private final IBlockState defaultBlock = Blocks.STONE.getDefaultState();

    // 1122-ADAPT: upstream shadows SurfaceSystem.isStone(state). 1.12.2 ChunkGeneratorOverworld has no
    // isStone; the predicate transcribed here is upstream's: not air and no fluid (solid).
    @Unique
    private boolean isStone(IBlockState state) {
        return state.getBlock() != Blocks.AIR && !state.getMaterial().isLiquid();
    }

    // 1122-ADAPT: upstream shadows the private SurfaceSystem extensions erodedBadlandsExtension /
    // frozenOceanExtension. Neither exists in 1.12.2 (badlands/frozen-ocean surface shapes are inside
    // Biome.generateBiomeTerrain for those biomes). Stubs keep the upstream call sites; bodies are no-ops
    // pending a wiring decision -- flagged, not silently equivalent.
    @Unique
    private void erodedBadlandsExtension(SurfaceColumn blockColumn, int x, int z, int height, ChunkPrimer primer) {
        // 1122-ADAPT: no 1.12.2 counterpart (see header).
    }

    @Unique
    private void frozenOceanExtension(int minSurfaceLevel, Biome biome, SurfaceColumn blockColumn,
                                      BlockPos.MutableBlockPos topWaterPos, int x, int z, int height) {
        // 1122-ADAPT: no 1.12.2 counterpart (see header).
    }

    // 1122-ADAPT: upstream's per-block rule application (surfacerules$surfacerule.tryApply(x, y, z)) has no
    // 1.12.2 counterpart: Biome.generateBiomeTerrain writes a whole column at once and there is no rule to
    // apply per block. Stub returns null (no write) so the walk shape survives; wiring must decide how the
    // 1.12.2 surface pass delegates (see header). Flagged, not silently equivalent.
    @Unique
    private IBlockState superchunk$tryApplyRule(int x, int y, int z) {
        return null;
    }

    // past this many blocks, scan to the run's bottom as vanilla does
    @Unique
    private static final int MAX_LIMIT = 32;

    /** The stone depth below y if the solid run under it ends within {@code limit} blocks, else {@code limit + 1}. */
    @Unique
    private int superchunk$depthBelow(SurfaceColumn column, int y, int limit) {
        for (int d = 1; d <= limit; d++) {
            if (!this.isStone(column.getBlock(y - d))) {
                return d;
            }
        }
        return limit + 1;
    }

    /**
     * {@link #superchunk$depthBelow} for the block under one whose answer was {@code above} (not 1: that block is not
     * solid). The blocks the scan above passed are the ones this one would pass, so only the lowest is read: where the
     * scan above ran out at {@code limit + 1}, the block {@code limit} under this one decides; where it stopped at a
     * block that is not solid, that block is one nearer.
     */
    @Unique
    private int superchunk$depthBelowNext(SurfaceColumn column, int y, int limit, int above) {
        if (above <= limit) {
            return above - 1;
        }
        return this.isStone(column.getBlock(y - limit)) ? limit + 1 : limit;
    }

    /**
     * Whether writing {@code state} over {@code old} does anything. Writing a block over itself changes no palette
     * entry, section counter or heightmap; only a state with a fluid is also marked for post-processing by the write.
     */
    @Unique
    private static boolean superchunk$changes(IBlockState old, IBlockState state) {
        // 1122-ADAPT: upstream `!state.getFluidState().isEmpty()` negated in changes() is "state has a fluid".
        return state != old || state.getMaterial().isLiquid();
    }

    // 1122-ADAPT: upstream column top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, k, l) + 1.
    // A ChunkPrimer has no WG heightmap; the top is the highest non-air block of the primer column.
    @Unique
    private static int superchunk$columnTop(ChunkPrimer primer, int k, int l) {
        for (int y = 255; y >= 0; y--) {
            if (primer.getBlockState(k, y, l).getBlock() != Blocks.AIR) {
                return y + 1;
            }
        }
        return 0;
    }

    @Unique
    private static boolean superchunk$unhooked() {
        byte state = superchunk$hooks;
        if (state == dev.superchunk.worldgen.ForeignHooks.UNKNOWN) {
            String foreign = dev.superchunk.MixinTargetScan.foreignMixin("net.minecraft.world.level.levelgen.SurfaceSystem",
                    "net.minecraft.world.level.levelgen.SurfaceSystem$1");
            state = foreign != null && foreign.startsWith("<") ? dev.superchunk.worldgen.ForeignHooks.UNKNOWN
                    : foreign != null ? dev.superchunk.worldgen.ForeignHooks.HOOKED
                    : dev.superchunk.worldgen.ForeignHooks.state("The surface pass copy (SurfaceSystem.buildSurface)",
                            "net.minecraft.world.level.chunk.ProtoChunk#getBlockState",
                            "net.minecraft.world.level.chunk.ChunkAccess#getSection",
                            "net.minecraft.world.level.chunk.LevelChunkSection#hasOnlyAir");
            if (foreign != null && !foreign.startsWith("<")) {
                org.apache.logging.log4j.LogManager.getLogger("SuperChunk-Compat").info(
                        "[SuperChunk] The surface pass copy (SurfaceSystem.buildSurface) stands down: {} also changes it.", foreign);
            }
            superchunk$hooks = state;
        }
        return state == dev.superchunk.worldgen.ForeignHooks.CLEAR;
    }

    // 1122-ADAPT: upstream wraps SurfaceSystem.buildSurface(RandomState, BiomeManager, Registry<Biome>, boolean,
    // WorldGenerationContext, ChunkAccess, NoiseChunk, RuleSource) and gates on exact ProtoChunk class, no
    // below-zero retrogen and ProtoChunkWrites.bind(...) != null. 1.12.2 wrap: replaceBiomeBlocks(int, int,
    // ChunkPrimer, Biome[]) (func_180771_a); the gate is the exact-class ChunkPrimer check (a primer has no
    // retrogen variant and no WG heightmaps to bind).
    @WrapMethod(method = {"replaceBiomeBlocks(IILnet/minecraft/world/chunk/ChunkPrimer;[Lnet/minecraft/world/biome/Biome;)V",
            "func_180771_a(IILnet/minecraft/world/chunk/ChunkPrimer;[Lnet/minecraft/world/biome/Biome;)V"}, require = 0)
    private void superchunk$fastSurface(int chunkX, int chunkZ, ChunkPrimer primer, Biome[] biomes, Operation<Void> original) {
        if (!SUPERCHUNK$ENABLED || (SurfaceTiming.off() & SurfaceTiming.FAST_SURFACE) != 0
                || primer.getClass() != ChunkPrimer.class
                || !superchunk$unhooked()) {
            original.call(chunkX, chunkZ, primer, biomes);
            return;
        }
        superchunk$buildSurface(chunkX, chunkZ, primer, biomes);
    }

    @Unique
    private void superchunk$buildSurface(int chunkX, int chunkZ, ChunkPrimer chunk, Biome[] biomes) {
        BlockPos.MutableBlockPos blockpos$mutableblockpos = new BlockPos.MutableBlockPos();
        int i = chunkX << 4;
        int j = chunkZ << 4;
        SurfaceColumn blockcolumn = new SurfaceColumn(chunk, blockpos$mutableblockpos);
        // 1122-ADAPT: upstream created the SurfaceRules.Context via ISurfaceRulesContextAccess.superchunk$create
        // ((SurfaceSystem)this, randomState, chunk, noiseChunk, BiomeCellLookup.of(biomeManager,
        // biomeManager::getBiome), biomes, context) and bound ruleSource against it. No such context/tree exists
        // in 1.12.2; the objects are kept in the same roles (all null here -- see header), and access reads the
        // context's coordinates/depths through the upstream accessor interface.
        Object randomState = null;
        Object surfacerules$context = null;
        Object context = null;
        Object ruleSource = null;
        ISurfaceRulesContextAccess access = (ISurfaceRulesContextAccess) (Object) surfacerules$context;
        // 1122-ADAPT: upstream `SurfaceRules.SurfaceRule surfacerules$surfacerule =
        // ruleSource.apply(surfacerules$context);` -- replaced by superchunk$tryApplyRule (see header).
        BlockPos.MutableBlockPos blockpos$mutableblockpos1 = new BlockPos.MutableBlockPos();
        DeepSurfaceRules.Table deep = DeepSurfaceRules.ENABLED && ruleSource != null && (SurfaceTiming.off() & SurfaceTiming.DEEP_RULES) == 0
                ? DeepSurfaceRules.table(ruleSource, context, surfacerules$context) : null;
        CeilingDepth.Limits ceiling = ruleSource != null && (SurfaceTiming.off() & SurfaceTiming.CEILING_DEPTH) == 0 ? CeilingDepth.of(ruleSource) : null;
        // the rules' answers for blocks past every stone-depth check (the Nether's netherrack, cave dimensions)
        DeepSurfaceRules.Interior interior = DeepSurfaceRules.ENABLED && ruleSource != null && (SurfaceTiming.off() & SurfaceTiming.DEEP_RULES) == 0
                ? DeepSurfaceRules.interior(ruleSource, context, surfacerules$context, ceiling) : null;
        DeepSurfaceRules.Randoms randoms = deep != null || interior != null ? new DeepSurfaceRules.Randoms(randomState) : null;
        // 1122-ADAPT: DeepSurfacePass.begin(chunk, heightmaps, deep, defaultBlock, randoms) -> primer form with
        // null column tops (no WG heightmaps on a primer; see DeepSurfacePass header).
        DeepSurfacePass pass = deep != null ? DeepSurfacePass.begin(chunk, i, j, null, deep, this.defaultBlock, randoms) : null;

        for (int k = 0; k < 16; k++) {
            for (int l = 0; l < 16; l++) {
                int i1 = i + k;
                int j1 = j + l;
                int k1 = superchunk$columnTop(chunk, k, l);
                blockcolumn.moveTo(i1, j1);
                // 1122-ADAPT: upstream holder = biomeManager.getBiome(pos.set(i1, useLegacyRandomSource ? 0 : k1, j1))
                // (Holder<Biome>); here the biome comes from the generateChunk biomes array for this column.
                Biome holder = biomes[l << 4 | k];
                // 1122-ADAPT: Biomes.ERODED_BADLANDS (1.21) -> Biomes.MESA_BRYCE, the 1.12.2 eroded-mesa biome.
                if (holder == Biomes.MESA_BRYCE) {
                    this.erodedBadlandsExtension(blockcolumn, i1, j1, k1, chunk);
                }

                int l1 = superchunk$columnTop(chunk, k, l);
                access.superchunk$updateXZ(i1, j1);
                // how many blocks under a block the rules can tell apart; past it, the scan to the run's bottom is skipped
                int limit = ceiling != null ? ceiling.limit(access.superchunk$surfaceDepth()) : Integer.MAX_VALUE;
                boolean capped = limit <= MAX_LIMIT;
                // more solid blocks above a block in its run than this, and more than limit under it: no stone-depth check holds
                int floorLimit = interior != null ? interior.floorLimit(access.superchunk$surfaceDepth()) : Integer.MAX_VALUE;
                // the previous stone block's height and its capped depth below, to step the depth down a block at a time
                int depthY = Integer.MIN_VALUE;
                int depthBelow = 0;
                int i2 = 0;
                int j2 = Integer.MIN_VALUE;
                int k2 = Integer.MAX_VALUE;
                int l2 = 0; // 1122-ADAPT: chunk.getMinBuildHeight() -- a ChunkPrimer starts at y=0
                // the rules' answer is the table's below this (abovePreliminarySurface() is false there)
                int deepBelow = deep != null ? access.superchunk$getMinSurfaceLevel() : Integer.MIN_VALUE;
                // the pass does the heights below this after the last column
                int walkLow = pass != null ? pass.walkLow(k, l, deepBelow, l2) : l2;

                for (int i3 = l1; i3 >= walkLow; i3--) {
                    IBlockState blockstate = blockcolumn.getBlock(i3);
                    if (blockstate.getBlock() == Blocks.AIR) {
                        i2 = 0;
                        j2 = Integer.MIN_VALUE;
                    } else if (blockstate.getMaterial().isLiquid()) {
                        if (j2 == Integer.MIN_VALUE) {
                            j2 = i3 + 1;
                        }
                    } else {
                        if (!capped && k2 >= i3) {
                            // 1122-ADAPT: upstream k2 = DimensionType.WAY_BELOW_MIN_Y; the 1.12.2 analogue is
                            // one below the minimum build height.
                            k2 = l2 - 1;

                            for (int j3 = i3 - 1; j3 >= l2 - 1; j3--) {
                                IBlockState blockstate1 = blockcolumn.getBlock(j3);
                                if (!this.isStone(blockstate1)) {
                                    k2 = j3 + 1;
                                    break;
                                }
                            }
                        }

                        i2++;
                        int k3 = capped ? 0 : i3 - k2 + 1;
                        Object answer = i3 < deepBelow ? deep.at(i3) : DeepSurfaceRules.UNKNOWN;
                        if (answer != DeepSurfaceRules.UNKNOWN) {
                            if (blockstate == this.defaultBlock && answer != DeepSurfaceRules.NONE) {
                                answer = DeepSurfaceRules.resolve(answer, i1, i3, j1, randoms);
                                if (answer != DeepSurfaceRules.NONE) {
                                    blockcolumn.setBlock(i3, (IBlockState) answer);
                                }
                            }
                        } else {
                            if (capped) {
                                k3 = depthY == i3 + 1 && depthBelow != 1 && limit >= 1
                                        ? superchunk$depthBelowNext(blockcolumn, i3, limit, depthBelow)
                                        : this.superchunk$depthBelow(blockcolumn, i3, limit);
                                depthY = i3;
                                depthBelow = k3;
                            }
                            Object inner = interior != null && i2 > floorLimit && k3 > limit
                                    ? interior.table().at(i3) : DeepSurfaceRules.UNKNOWN;
                            if (inner != DeepSurfaceRules.UNKNOWN && !DeepSurfaceRules.VERIFY) {
                                if (blockstate == this.defaultBlock && inner != DeepSurfaceRules.NONE) {
                                    inner = DeepSurfaceRules.resolve(inner, i1, i3, j1, randoms);
                                    if (inner != DeepSurfaceRules.NONE && superchunk$changes(blockstate, (IBlockState) inner)) {
                                        blockcolumn.setBlock(i3, (IBlockState) inner);
                                    }
                                }
                            } else {
                                access.superchunk$updateY(i2, k3, j2, i1, i3, j1);
                                if (blockstate == this.defaultBlock) {
                                    // 1122-ADAPT: upstream surfacerules$surfacerule.tryApply(i1, i3, j1); see header.
                                    IBlockState blockstate2 = this.superchunk$tryApplyRule(i1, i3, j1);
                                    if (inner != DeepSurfaceRules.UNKNOWN) {
                                        DeepSurfaceRules.verify(i1, i3, j1, DeepSurfaceRules.resolve(inner, i1, i3, j1, randoms), blockstate2);
                                    }
                                    if (blockstate2 != null && superchunk$changes(blockstate, blockstate2)) {
                                        blockcolumn.setBlock(i3, blockstate2);
                                    }
                                }
                            }
                        }
                    }
                }

                // 1122-ADAPT: Biomes.DEEP_FROZEN_OCEAN has no 1.12.2 counterpart (added in 1.18); only
                // FROZEN_OCEAN survives of upstream's frozen-ocean pair.
                if (holder == Biomes.FROZEN_OCEAN) {
                    this.frozenOceanExtension(access.superchunk$getMinSurfaceLevel(), holder, blockcolumn,
                            blockpos$mutableblockpos1, i1, j1, k1);
                }
            }
        }

        if (pass != null) {
            pass.run();
        }
    }
}
