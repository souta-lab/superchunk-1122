package dev.superchunk.worldgen;

import net.minecraft.block.Block;
import net.minecraft.block.BlockDynamicLiquid;
import net.minecraft.block.BlockStaticLiquid;
import net.minecraft.block.properties.PropertyInteger;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;
import net.minecraft.world.WorldProvider;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;

import java.lang.reflect.Method;

/**
 * Chunk-direct replacement for the vanilla 1.12.2 ICE/snow pass at the end of
 * {@code ChunkGeneratorOverworld.populate} (design: q-superchunk-port-0320,
 * pi-out-cand3.md in night-queue/sc-next320-1216).
 *
 * <p>The vanilla loop walks a 16x16 square starting at chunk origin + (8, 8),
 * so its 256 columns straddle four chunks: (x,z), (x+1,z), (x,z+1),
 * (x+1,z+1). Per column it resolves the precipitation height, biome,
 * block light and block state through {@code World}, each of which re-resolves
 * the chunk. This class resolves the four chunks once and reads/writes them
 * directly, statement-for-statement:
 *
 * <ul>
 *   <li>{@code getPrecipitationHeight}, {@code getBiome}, {@code getLightFor}
 *       and {@code getBlockState} are the same {@code Chunk} methods
 *       {@code World} delegates to.</li>
 *   <li>The write is {@code Chunk.setBlockState} (the storage, heightmap and
 *       skylight work {@code World.setBlockState} performs) followed by
 *       {@code World.updateObservingBlocksAt}, which the flags=2 vanilla call
 *       also runs. A write is routed back through
 *       {@code World.setBlockState(pos, state, 2)} whenever vanilla could do
 *       more than that: populated chunk (flag-2 client notification) or a
 *       light opacity/value change (vanilla's {@code checkLight}).</li>
 *   <li>The pass consumes zero {@code Random} values and the Forge
 *       {@code TerrainGen.populate(..., ICE)} event is still fired exactly
 *       once by the wrapping mixin before this runs, so the random stream and
 *       the event contract are unchanged.</li>
 * </ul>
 *
 * <p>The whole pass stands down (the mixin lets the vanilla loop run) for
 * client worlds, snapshot capture, the debug world type, overridden
 * World/WorldProvider methods the replica duplicates, non-vanilla block
 * classes, or when any of the four chunks is not already loaded.
 *
 * <p>Kill switch: {@code -Dsuperchunk.worldgen.icePass=false}.
 */
public final class IcePass {

    public static final boolean ENABLED =
            !"false".equalsIgnoreCase(System.getProperty("superchunk.worldgen.icePass", "true"));

    // Firing evidence (q-superchunk-port-0328): until these counters
    // existed, the pass had no observable signal at all — a bench could
    // not tell whether the fast loop ever ran. Surfaced through
    // /sc chunksystem (iceFired / iceStandDown).
    /** generate() ran the chunk-direct loop to completion. */
    public static final java.util.concurrent.atomic.AtomicLong STAT_FIRED =
            new java.util.concurrent.atomic.AtomicLong();
    /** generate() stood down (a target chunk was not loaded) and the vanilla loop ran instead. */
    public static final java.util.concurrent.atomic.AtomicLong STAT_STAND_DOWN =
            new java.util.concurrent.atomic.AtomicLong();

    private IcePass() {
    }

    // ---- stand-down checks -------------------------------------------------

    // q-superchunk-port-0341: per-class caches (the previous single static
    // Boolean reused the first world/provider class's verdict for every
    // other class) and SRG alias resolution (the previous lookup used MCP
    // names only, which never resolve in the reobfuscated production
    // runtime, so applicable() rejected 618/618 calls — q-0338).
    private static final java.util.concurrent.ConcurrentHashMap<Class<?>, Boolean> WORLD_METHODS =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.ConcurrentHashMap<Class<?>, Boolean> PROVIDER_METHODS =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile Boolean blockClassesVanilla;

    public static final java.util.concurrent.atomic.AtomicLong STAT_REASON_DISABLED =
            new java.util.concurrent.atomic.AtomicLong();
    public static final java.util.concurrent.atomic.AtomicLong STAT_REASON_WORLD =
            new java.util.concurrent.atomic.AtomicLong();
    public static final java.util.concurrent.atomic.AtomicLong STAT_REASON_PROVIDER =
            new java.util.concurrent.atomic.AtomicLong();
    public static final java.util.concurrent.atomic.AtomicLong STAT_REASON_BLOCKS =
            new java.util.concurrent.atomic.AtomicLong();
    public static final java.util.concurrent.atomic.AtomicLong STAT_REASON_ENV =
            new java.util.concurrent.atomic.AtomicLong();
    public static final java.util.concurrent.atomic.AtomicLong STAT_APPLICABLE_PASS =
            new java.util.concurrent.atomic.AtomicLong();

    private static boolean declaredIn(Class<?> owner, Class<?> cls, Class<?>[] params, String... names) {
        for (Method m : cls.getMethods()) {
            if (m.getDeclaringClass() != owner) continue;
            for (String n : names) if (m.getName().equals(n) && java.util.Arrays.equals(m.getParameterTypes(), params)) return true;
        }
        return false;
    }

    private static boolean checkWorldMethods(Class<?> cls) {
        return declaredIn(World.class, cls, new Class<?>[]{BlockPos.class}, "canBlockFreezeWater", "func_175675_v")
                && declaredIn(World.class, cls, new Class<?>[]{BlockPos.class, boolean.class}, "canSnowAt", "func_175708_f")
                && declaredIn(World.class, cls, new Class<?>[]{BlockPos.class}, "getPrecipitationHeight", "func_175725_q", "func_177440_h")
                && declaredIn(World.class, cls, new Class<?>[]{EnumSkyBlock.class, BlockPos.class}, "getLightFor", "func_175642_b")
                && declaredIn(World.class, cls, new Class<?>[]{BlockPos.class}, "getBlockState", "func_180495_p")
                && declaredIn(World.class, cls, new Class<?>[]{BlockPos.class, IBlockState.class, int.class}, "setBlockState", "func_180501_a")
                && declaredIn(World.class, cls, new Class<?>[]{BlockPos.class, Block.class}, "updateObservingBlocksAt", "func_190522_c")
                && declaredIn(World.class, cls, new Class<?>[]{BlockPos.class}, "getBiome", "func_177411_a");
    }

    private static boolean checkProviderMethods(Class<?> cls) {
        return declaredIn(WorldProvider.class, cls, new Class<?>[]{BlockPos.class, boolean.class}, "canBlockFreeze")
                && declaredIn(WorldProvider.class, cls, new Class<?>[]{BlockPos.class, boolean.class}, "canSnowAt");
    }

    private static boolean checkBlockClasses() {
        return Blocks.ICE.getClass().getName().equals("net.minecraft.block.BlockIce")
                && Blocks.SNOW_LAYER.getClass().getName().equals("net.minecraft.block.BlockSnow")
                && Blocks.PACKED_ICE.getClass().getName().equals("net.minecraft.block.BlockPackedIce")
                && Blocks.BARRIER.getClass().getName().equals("net.minecraft.block.BlockBarrier")
                && Blocks.WATER instanceof BlockStaticLiquid
                && Blocks.FLOWING_WATER instanceof BlockDynamicLiquid;
    }

    /** Whether the fast path may run in this world. Any doubt stands down. */
    public static boolean applicable(World world) {
        if (!ENABLED) { STAT_REASON_DISABLED.incrementAndGet(); return false; }
        if (world == null || world.isRemote || world.captureBlockSnapshots
                || world.getWorldType() == WorldType.DEBUG_ALL_BLOCK_STATES
                || world.provider == null) { STAT_REASON_ENV.incrementAndGet(); return false; }
        Boolean w = WORLD_METHODS.computeIfAbsent(world.getClass(), IcePass::checkWorldMethods);
        if (!w) { STAT_REASON_WORLD.incrementAndGet(); return false; }
        Boolean p = PROVIDER_METHODS.computeIfAbsent(world.provider.getClass(), IcePass::checkProviderMethods);
        if (!p) { STAT_REASON_PROVIDER.incrementAndGet(); return false; }
        Boolean b = blockClassesVanilla;
        if (b == null) { b = checkBlockClasses(); blockClassesVanilla = b; }
        if (!b) { STAT_REASON_BLOCKS.incrementAndGet(); return false; }
        STAT_APPLICABLE_PASS.incrementAndGet();
        return true;
    }

    // ---- generation --------------------------------------------------------

    /**
     * Runs the ICE/snow pass for chunk {@code (chunkX, chunkZ)}.
     *
     * @return false when any of the four target chunks is not already loaded,
     *         in which case nothing was written and the caller must let the
     *         vanilla loop run (it performs any loading in its own order).
     */
    public static boolean generate(World world, int chunkX, int chunkZ) {
        Chunk[] chunks = new Chunk[4];
        for (int dz = 0; dz <= 1; dz++) {
            for (int dx = 0; dx <= 1; dx++) {
                Chunk c = world.getChunkProvider().getLoadedChunk(chunkX + dx, chunkZ + dz);
                if (c == null) {
                    STAT_STAND_DOWN.incrementAndGet();
                    return false;
                }
                chunks[dx + dz * 2] = c;
            }
        }
        int baseX = chunkX * 16 + 8;
        int baseZ = chunkZ * 16 + 8;
        for (int k2 = 0; k2 < 16; ++k2) {
            for (int j3 = 0; j3 < 16; ++j3) {
                int wx = baseX + k2;
                int wz = baseZ + j3;
                Chunk chunk = chunks[(wx >> 4) - chunkX + ((wz >> 4) - chunkZ) * 2];
                BlockPos blockpos1 = chunk.getPrecipitationHeight(new BlockPos(wx, 0, wz));
                BlockPos blockpos2 = blockpos1.down();

                if (canBlockFreezeWater(world, chunk, blockpos2)) {
                    write(world, chunk, blockpos2, Blocks.ICE.getDefaultState());
                }
                if (canSnowAt(world, chunk, blockpos1)) {
                    write(world, chunk, blockpos1, Blocks.SNOW_LAYER.getDefaultState());
                }
            }
        }
        STAT_FIRED.incrementAndGet();
        return true;
    }

    /** Replica of {@code World.canBlockFreezeBody(pos, false)} on the cached chunk. */
    private static boolean canBlockFreezeWater(World world, Chunk chunk, BlockPos pos) {
        Biome biome = chunk.getBiome(pos, world.provider.getBiomeProvider());
        float temp = biome.getTemperature(pos);
        if (temp >= 0.15F) {
            return false;
        }
        int y = pos.getY();
        if (y < 0 || y >= 256 || chunk.getLightFor(EnumSkyBlock.BLOCK, pos) >= 10) {
            return false;
        }
        IBlockState state = chunk.getBlockState(pos);
        Block block = state.getBlock();
        if (block != Blocks.WATER && block != Blocks.FLOWING_WATER) {
            return false;
        }
        PropertyInteger level = block == Blocks.WATER
                ? BlockStaticLiquid.LEVEL : BlockDynamicLiquid.LEVEL;
        return state.getValue(level) == 0;
    }

    /** Replica of {@code World.canSnowAtBody(pos, true)} on the cached chunk. */
    private static boolean canSnowAt(World world, Chunk chunk, BlockPos pos) {
        Biome biome = chunk.getBiome(pos, world.provider.getBiomeProvider());
        float temp = biome.getTemperature(pos);
        if (temp >= 0.15F) {
            return false;
        }
        int y = pos.getY();
        if (y < 0 || y >= 256 || chunk.getLightFor(EnumSkyBlock.BLOCK, pos) >= 10) {
            return false;
        }
        IBlockState state = chunk.getBlockState(pos);
        // canPlaceBlockAt reads the block below through World; the block below
        // is in this same chunk (same x/z column), and calling the real method
        // keeps its exact semantics including the post-ICE-write state.
        return state.getBlock().isAir(state, world, pos)
                && Blocks.SNOW_LAYER.canPlaceBlockAt(world, pos);
    }

    /**
     * One write. Chunk-direct unless vanilla's {@code World.setBlockState}
     * could do more for this block (populated chunk or light change), in
     * which case the verbatim vanilla call is used for that block.
     */
    private static void write(World world, Chunk chunk, BlockPos pos, IBlockState newState) {
        if (chunk.isPopulated()) {
            world.setBlockState(pos, newState, 2);
            return;
        }
        IBlockState oldState = chunk.getBlockState(pos);
        if (newState.getLightOpacity(world, pos) != oldState.getLightOpacity(world, pos)
                || newState.getLightValue(world, pos) != oldState.getLightValue(world, pos)) {
            world.setBlockState(pos, newState, 2);
            return;
        }
        chunk.setBlockState(pos.toImmutable(), newState);
        world.updateObservingBlocksAt(pos, newState.getBlock());
    }
}
