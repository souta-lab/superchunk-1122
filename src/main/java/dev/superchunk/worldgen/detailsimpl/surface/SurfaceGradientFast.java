package dev.superchunk.worldgen.detailsimpl.surface;

import dev.superchunk.worldgen.FastChunkBuilder;
import dev.superchunk.worldgen.FastRandom;
import net.minecraft.block.Block;
import net.minecraft.block.BlockSand;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.ChunkPrimer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 1.12.2 bedrock vertical-gradient and direct-primer biome terrain engine for
 * {@code MixinSurfaceGradientRandom} (and invoked directly by {@link SurfaceSystemFast}).
 *
 * <p>In 1.12.2, {@code Biome.generateBiomeTerrain} executes the vertical-gradient bedrock check
 * {@code if (j1 <= rand.nextInt(5))} 256 times per column (65,536 times per chunk), even across
 * {@code y = 255..5} where the inequality is unconditionally false, while decoding every air
 * and deep-stone block through {@code ChunkPrimer.getBlockState} ({@code BLOCK_STATE_IDS.getByValue})
 * and allocating a fresh {@link BlockPos.MutableBlockPos} per column.
 *
 * <p>This helper preserves 100% bit-exactness with vanilla {@code Biome.generateBiomeTerrain}:
 * <ul>
 *   <li>Uses {@link FastRandom#skipNextInt5(int)} for {@code y >= 5} (skipping modulo while
 *       preserving the exact 48-bit LCG state, including the {@code bits >= 2147483645}
 *       rejection-sampling boundary) and {@link FastRandom#nextInt5()} for {@code y = 4..0}.
 *       Non-{@link FastRandom} instances fall back to {@code rand.nextInt(5)}.</li>
 *   <li>Reads and writes {@code ChunkPrimer}'s backing {@code char[]} directly (exact-class
 *       gate: modded {@link ChunkPrimer} subclasses fall back to vanilla), skipping all-air sky
 *       runs and deep solid-stone runs ({@code j == 0}) without touching {@code BLOCK_STATE_IDS}.</li>
 *   <li>Non-canonical state IDs (water, modded stone variants, modded air-material blocks)
 *       decode via {@code BLOCK_STATE_IDS.getByValue} so modded primers remain bit-exact.</li>
 *   <li>Calls {@link SurfaceMemoScope#notifyDirectWrite()} after mutating {@code char[]} so
 *       {@code MixinSurfaceColumnMemo} never observes stale cached entries if a modded biome
 *       reads the same column after {@code generateBiomeTerrain}.</li>
 * </ul>
 *
 * <p>Kill switch: {@code -Dsuperchunk.worldgen.surfaceGradientRandom=false}.
 */
public final class SurfaceGradientFast {

    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-Worldgen");
    private static final AtomicBoolean LOGGED = new AtomicBoolean();

    public static final boolean ENABLED = Boolean.parseBoolean(
            System.getProperty("superchunk.worldgen.surfaceGradientRandom", "true"));

    private static volatile StateIds cachedIds;

    private SurfaceGradientFast() {
    }

    /**
     * Attempts to execute {@code Biome.generateBiomeTerrain} on the direct-primer + fast
     * bedrock-gradient path. Returns {@code true} if handled (caller should cancel vanilla),
     * or {@code false} if preconditions are not met (caller should let vanilla run).
     */
    public static boolean tryGenerateBiomeTerrain(
            Biome biome,
            World worldIn,
            Random rand,
            ChunkPrimer primer,
            int x,
            int z,
            double noiseVal) {
        if (!ENABLED || primer == null || primer.getClass() != ChunkPrimer.class) {
            return false;
        }
        char[] data = FastChunkBuilder.primerData(primer);
        if (data == null) {
            return false;
        }
        StateIds ids = StateIds.get();
        if (ids == null) {
            return false;
        }
        if (LOGGED.compareAndSet(false, true)) {
            LOGGER.info("[surfacegradient] fast bedrock-gradient & direct-primer biome terrain active");
        }
        generateBiomeTerrainDirect(biome, worldIn, rand, data, x, z, noiseVal, worldIn.getSeaLevel(), null, ids);
        return true;
    }

    /**
     * Direct-array execution of {@code Biome.generateBiomeTerrain} using a caller-supplied
     * {@code char[]} primer backing array and optional reusable {@link BlockPos.MutableBlockPos}.
     */
    public static void generateBiomeTerrainDirect(
            Biome biome,
            World worldIn,
            Random rand,
            char[] data,
            int x,
            int z,
            double noiseVal,
            int seaLevel,
            BlockPos.MutableBlockPos reusablePos) {
        StateIds ids = StateIds.get();
        if (ids == null) {
            throw new IllegalStateException("Minecraft block states not initialized");
        }
        generateBiomeTerrainDirect(biome, worldIn, rand, data, x, z, noiseVal, seaLevel, reusablePos, ids);
    }

    static void generateBiomeTerrainDirect(
            Biome biome,
            World worldIn,
            Random rand,
            char[] data,
            int x,
            int z,
            double noiseVal,
            int seaLevel,
            BlockPos.MutableBlockPos reusablePos,
            StateIds ids) {
        generateBiomeTerrainDirectWithBlocks(
                biome, biome.topBlock, biome.fillerBlock,
                worldIn, rand, data, x, z, noiseVal, seaLevel, reusablePos, ids);
    }

    static void generateBiomeTerrainDirectWithBlocks(
            Biome biome,
            IBlockState initialTopBlock,
            IBlockState initialFillerBlock,
            World worldIn,
            Random rand,
            char[] data,
            int x,
            int z,
            double noiseVal,
            int seaLevel,
            BlockPos.MutableBlockPos reusablePos,
            StateIds ids) {
        IBlockState topState = initialTopBlock;
        IBlockState fillerState = initialFillerBlock;
        char origTopId = stateId(topState);
        char origFillerId = stateId(fillerState);
        char topId = origTopId;
        char fillerId = origFillerId;
        int j = -1;
        int k = (int) (noiseVal / 3.0D + 3.0D + rand.nextDouble() * 0.25D);
        int l = x & 15;
        int i1 = z & 15;
        // ChunkPrimer layout is x << 12 | z << 8 | y (ChunkPrimer.getBlockIndex).
        // q-superchunk-port-0460: this was (i1 << 12) | (l << 8), transposing x/z
        // so the surface pass painted the transposed column; invisible on flat
        // terrain but bit-divergent on steep columns (mutated savanna gate chunks).
        int colBase = (l << 12) | (i1 << 8);
        FastRandom fastRand = (rand instanceof FastRandom) ? (FastRandom) rand : null;
        char airId = ids.airId;
        char stoneId = ids.stoneId;

        // Phase 1: Sky fast-skip (y = 255 down to 5 while raw == airId).
        // For y >= 5, y <= rand.nextInt(5) is always false, and air only sets j = -1 (already -1).
        int j1 = 255;
        while (j1 >= 5 && data[colBase | j1] == airId) {
            j1--;
        }
        int skySkipped = 255 - j1;
        if (skySkipped > 0) {
            if (fastRand != null) {
                fastRand.skipNextInt5(skySkipped);
            } else {
                for (int s = 0; s < skySkipped; s++) {
                    rand.nextInt(5);
                }
            }
        }

        // Phase 2: Above-bedrock column scan (j1 down to 5).
        // y <= rand.nextInt(5) is always false here; advance 1 nextInt(5) per y.
        for (; j1 >= 5; --j1) {
            if (fastRand != null) {
                fastRand.skipNextInt5(1);
            } else {
                rand.nextInt(5);
            }

            char raw = data[colBase | j1];
            if (raw == airId) {
                j = -1;
                continue;
            }
            if (raw == stoneId) {
                if (j == 0) {
                    continue;
                }
            } else {
                IBlockState decoded = Block.BLOCK_STATE_IDS.getByValue(raw);
                if (decoded == null || decoded.getMaterial() == Material.AIR) {
                    j = -1;
                    continue;
                }
                if (decoded.getBlock() != Blocks.STONE) {
                    continue;
                }
            }

            if (j == -1) {
                if (k <= 0) {
                    topState = ids.airState;
                    topId = airId;
                    fillerState = ids.stoneState;
                    fillerId = stoneId;
                } else if (j1 >= seaLevel - 4 && j1 <= seaLevel + 1) {
                    topState = initialTopBlock;
                    topId = origTopId;
                    fillerState = initialFillerBlock;
                    fillerId = origFillerId;
                }

                if (j1 < seaLevel && (topState == null || topState.getMaterial() == Material.AIR)) {
                    if (reusablePos == null) {
                        reusablePos = new BlockPos.MutableBlockPos();
                    }
                    if (biome.getTemperature(reusablePos.setPos(x, j1, z)) < 0.15F) {
                        topState = ids.iceState;
                        topId = ids.iceId;
                    } else {
                        topState = ids.waterState;
                        topId = ids.waterId;
                    }
                }

                j = k;

                if (j1 >= seaLevel - 1) {
                    data[colBase | j1] = topId;
                } else if (j1 < seaLevel - 7 - k) {
                    topState = ids.airState;
                    topId = airId;
                    fillerState = ids.stoneState;
                    fillerId = stoneId;
                    data[colBase | j1] = ids.gravelId;
                } else {
                    data[colBase | j1] = fillerId;
                }
            } else if (j > 0) {
                --j;
                data[colBase | j1] = fillerId;

                if (j == 0 && fillerState != null && fillerState.getBlock() == Blocks.SAND && k > 1) {
                    j = rand.nextInt(4) + Math.max(0, j1 - 63);
                    if (fillerState.getValue(BlockSand.VARIANT) == BlockSand.EnumType.RED_SAND) {
                        fillerState = ids.redSandstoneState;
                        fillerId = ids.redSandstoneId;
                    } else {
                        fillerState = ids.sandstoneState;
                        fillerId = ids.sandstoneId;
                    }
                }
            }
        }

        // Phase 3: Bedrock vertical-gradient zone (y = 4 down to 0).
        for (; j1 >= 0; --j1) {
            int r = (fastRand != null) ? fastRand.nextInt5() : rand.nextInt(5);
            if (j1 <= r) {
                data[colBase | j1] = ids.bedrockId;
                continue;
            }

            char raw = data[colBase | j1];
            if (raw == airId) {
                j = -1;
                continue;
            }
            if (raw == stoneId) {
                if (j == 0) {
                    continue;
                }
            } else {
                IBlockState decoded = Block.BLOCK_STATE_IDS.getByValue(raw);
                if (decoded == null || decoded.getMaterial() == Material.AIR) {
                    j = -1;
                    continue;
                }
                if (decoded.getBlock() != Blocks.STONE) {
                    continue;
                }
            }

            if (j == -1) {
                if (k <= 0) {
                    topState = ids.airState;
                    topId = airId;
                    fillerState = ids.stoneState;
                    fillerId = stoneId;
                } else if (j1 >= seaLevel - 4 && j1 <= seaLevel + 1) {
                    topState = initialTopBlock;
                    topId = origTopId;
                    fillerState = initialFillerBlock;
                    fillerId = origFillerId;
                }

                if (j1 < seaLevel && (topState == null || topState.getMaterial() == Material.AIR)) {
                    if (reusablePos == null) {
                        reusablePos = new BlockPos.MutableBlockPos();
                    }
                    if (biome.getTemperature(reusablePos.setPos(x, j1, z)) < 0.15F) {
                        topState = ids.iceState;
                        topId = ids.iceId;
                    } else {
                        topState = ids.waterState;
                        topId = ids.waterId;
                    }
                }

                j = k;

                if (j1 >= seaLevel - 1) {
                    data[colBase | j1] = topId;
                } else if (j1 < seaLevel - 7 - k) {
                    topState = ids.airState;
                    topId = airId;
                    fillerState = ids.stoneState;
                    fillerId = stoneId;
                    data[colBase | j1] = ids.gravelId;
                } else {
                    data[colBase | j1] = fillerId;
                }
            } else if (j > 0) {
                --j;
                data[colBase | j1] = fillerId;

                if (j == 0 && fillerState != null && fillerState.getBlock() == Blocks.SAND && k > 1) {
                    j = rand.nextInt(4) + Math.max(0, j1 - 63);
                    if (fillerState.getValue(BlockSand.VARIANT) == BlockSand.EnumType.RED_SAND) {
                        fillerState = ids.redSandstoneState;
                        fillerId = ids.redSandstoneId;
                    } else {
                        fillerState = ids.sandstoneState;
                        fillerId = ids.sandstoneId;
                    }
                }
            }
        }

        SurfaceMemoScope.notifyDirectWrite();
    }

    private static char stateId(IBlockState state) {
        return (char) Block.BLOCK_STATE_IDS.get(state);
    }

    static final class StateIds {
        final IBlockState airState;
        final char airId;
        final IBlockState stoneState;
        final char stoneId;
        final IBlockState grassState;
        final IBlockState dirtState;
        final IBlockState coarseDirtState;
        final IBlockState podzolState;
        final IBlockState gravelState;
        final char bedrockId;
        final char gravelId;
        final IBlockState waterState;
        final char waterId;
        final IBlockState iceState;
        final char iceId;
        final IBlockState sandstoneState;
        final char sandstoneId;
        final IBlockState redSandstoneState;
        final char redSandstoneId;

        private StateIds() {
            this.airState = Blocks.AIR.getDefaultState();
            this.airId = stateId(this.airState);
            this.stoneState = Blocks.STONE.getDefaultState();
            this.stoneId = stateId(this.stoneState);
            this.grassState = Blocks.GRASS.getDefaultState();
            this.dirtState = Blocks.DIRT.getDefaultState();
            this.coarseDirtState = Blocks.DIRT.getDefaultState()
                    .withProperty(net.minecraft.block.BlockDirt.VARIANT, net.minecraft.block.BlockDirt.DirtType.COARSE_DIRT);
            this.podzolState = Blocks.DIRT.getDefaultState()
                    .withProperty(net.minecraft.block.BlockDirt.VARIANT, net.minecraft.block.BlockDirt.DirtType.PODZOL);
            this.gravelState = Blocks.GRAVEL.getDefaultState();
            this.bedrockId = stateId(Blocks.BEDROCK.getDefaultState());
            this.gravelId = stateId(this.gravelState);
            this.waterState = Blocks.WATER.getDefaultState();
            this.waterId = stateId(this.waterState);
            this.iceState = Blocks.ICE.getDefaultState();
            this.iceId = stateId(this.iceState);
            this.sandstoneState = Blocks.SANDSTONE.getDefaultState();
            this.sandstoneId = stateId(this.sandstoneState);
            this.redSandstoneState = Blocks.RED_SANDSTONE.getDefaultState();
            this.redSandstoneId = stateId(this.redSandstoneState);
        }

        static StateIds get() {
            StateIds ids = cachedIds;
            if (ids != null) {
                return ids;
            }
            if (Blocks.AIR == null || Blocks.STONE == null || Blocks.BEDROCK == null) {
                return null;
            }
            ids = new StateIds();
            cachedIds = ids;
            return ids;
        }
    }
}
