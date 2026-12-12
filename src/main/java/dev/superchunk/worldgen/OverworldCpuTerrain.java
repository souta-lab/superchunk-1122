package dev.superchunk.worldgen;

import dev.superchunk.SuperChunkMod;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import net.minecraft.world.gen.ChunkGeneratorSettings;

import java.lang.reflect.Field;

import static dev.superchunk.gpu.Mc1122OverworldParams.HEIGHTMAP_SIZE;

/**
 * CPU wiring for {@link FastNoiseOctaves#setBlocksInChunkAirSkipping}
 * (q-superchunk-port-0217 residual R1, wired by q-superchunk-port-0220).
 *
 * <p>The GPU bridge ({@code OverworldGpuTerrain}) captures its parameters
 * before vanilla runs: octave tables via {@code Mc1122OverworldParams}, the
 * biome grid, settings and block ids, then replaces the whole
 * {@code setBlocksInChunk} call. The CPU equivalent needs none of that
 * reconstruction for the interpolation step itself: vanilla
 * {@code generateHeightmap} has already run (on the fast-noise path when
 * {@code worldgen.fastNoise} is on, via {@code NoiseGeneratorOctavesMixin})
 * and left the finished density grid in the generator's {@code heightMap}
 * field. This class captures exactly the remaining parameters the
 * interpolation consumes — that heightMap, {@code settings.seaLevel} and
 * the stone / ocean block-state ids — and runs the air-skipping
 * interpolation over the primer's backing array.
 *
 * <p>Governed by the same {@code worldgen.fastNoise} toggle as the noise
 * wiring: with the toggle off, or on any capture failure, this returns
 * false and vanilla's own interpolation runs untouched. The air-skipping
 * variant only ever writes non-air cells, so any pre-existing primer
 * content in air positions is preserved exactly as the GPU path's
 * {@code applyPrimer} preserves it.
 */
public final class OverworldCpuTerrain {

    private OverworldCpuTerrain() {
    }

    /**
     * Runs the air-skipping interpolation for {@code generator} using the
     * heightMap vanilla's {@code generateHeightmap} just produced.
     *
     * @return true when the primer was fully written and the caller should
     *         cancel the rest of vanilla {@code setBlocksInChunk}
     */
    public static boolean trySetBlocksAfterHeightmap(ChunkGeneratorOverworld generator, ChunkPrimer primer) {
        if (!SuperChunkMod.config().fastNoise()
                || generator == null || generator.getClass() != ChunkGeneratorOverworld.class
                || primer == null || primer.getClass() != ChunkPrimer.class) {
            return false;
        }
        char[] data = FastChunkBuilder.primerData(primer);
        if (data == null || data.length < 65536) {
            return false;
        }
        try {
            double[] heightMap = (double[]) Fields.HEIGHT_MAP.get(generator);
            if (heightMap == null || heightMap.length < HEIGHTMAP_SIZE) {
                return false;
            }
            ChunkGeneratorSettings settings = (ChunkGeneratorSettings) Fields.SETTINGS.get(generator);
            if (settings == null) {
                return false;
            }
            IBlockState ocean = (IBlockState) Fields.OCEAN.get(generator);
            int stoneId = Block.BLOCK_STATE_IDS.get(Blocks.STONE.getDefaultState());
            int oceanId = Block.BLOCK_STATE_IDS.get(ocean);
            if (stoneId <= 0 || stoneId > Character.MAX_VALUE
                    || oceanId <= 0 || oceanId > Character.MAX_VALUE) {
                return false;
            }
            FastNoiseOctaves.setBlocksInChunkAirSkipping(
                    heightMap, settings.seaLevel, (char) stoneId, (char) oceanId, data, 0);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return false;
        }
    }

    private static final class Fields {
        private static final Field HEIGHT_MAP = overworld("heightMap", "field_185998_q");
        private static final Field SETTINGS = overworld("settings", "field_186000_s");
        private static final Field OCEAN = overworld("oceanBlock", "field_186001_t");

        private static Field overworld(String mcp, String srg) {
            try {
                Field field;
                try {
                    field = ChunkGeneratorOverworld.class.getDeclaredField(mcp);
                } catch (NoSuchFieldException missingMcp) {
                    field = ChunkGeneratorOverworld.class.getDeclaredField(srg);
                }
                field.setAccessible(true);
                return field;
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Missing terrain field ChunkGeneratorOverworld." + mcp, e);
            }
        }
    }
}
