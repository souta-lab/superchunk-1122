package dev.superchunk.worldgen.detailsimpl.surface;

// 1122-ADAPT: transcribed from upstream dev.superchunk.worldgen.SurfaceColumn. Upstream it implements the
// 1.21 BlockColumn interface over a ProtoChunk; 1.12.2 has no BlockColumn, no ProtoChunk and no sections at
// generation time, so the backing store is a ChunkPrimer (fixed height 256, minBuild 0) read with
// primer.getBlockState(x & 15, y, z & 15) / written with primer.setBlockState(...). The section-at-a-time
// read becomes a 16-high read from the primer (a primer has no hasOnlyAir() section fast path; every block
// is read individually, so the "whole section is air" branch reads the 16 blocks instead of stamping air --
// same memo entries, same soundness argument). Heightmap writes (ProtoChunkWrites.setInColumn) and the
// fluid post-processing mark have no ChunkPrimer counterpart -- 1.12.2 heightmaps are computed later when
// the Chunk is built from the primer -- so a write is primer.setBlockState only, noted inline. BlockState ->
// IBlockState, Blocks.AIR.getDefaultState(), getFluidState().isEmpty() -> !getMaterial().isLiquid().

import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.ChunkPrimer;

/**
 * The block column {@code SurfaceSystem.buildSurface} works on, for {@code MixinSurfaceSystemFast}'s copy of that
 * method: vanilla's anonymous column with {@code MixinSurfaceColumnMemo}'s memo built in. A read of a height not held
 * yet reads the column's 16 blocks of that section, the way {@code ProtoChunk.getBlockState} reads each. A write is
 * vanilla's (inside the generation height: the lean {@code ProtoChunk.setBlockState} of {@link ProtoChunkWrites},
 * which skips the heightmap updates that cannot change anything, then the fluid post-processing mark) and updates the
 * memo. The memo is sound because nothing else writes the column while its surface is built.
 *
 * <p><b>1.12.2 transcription notes.</b> There is no anonymous {@code BlockColumn} and no {@code ProtoChunk} here:
 * the column is read from / written to a {@link ChunkPrimer} (see the file-header 1122-ADAPT block). The primer's
 * coordinates are chunk-local, so the world x/z only identify the column for the memo epoch; all primer access
 * masks them with {@code & 15} exactly as upstream's section reads did.
 * <p>{@code ProtoChunkWrites} is referenced in upstream's javadoc only in this file; the 1.12.2 write path noted
 * below replaces its {@code setInColumn} call (1122-ADAPT dependency: that class is not ported in this tree).
 */
public final class SurfaceColumn {

    // 1122-ADAPT: ProtoChunk -> ChunkPrimer; Heightmap[] heightmaps -> gone (no WG heightmaps on a primer).
    private final ChunkPrimer chunk;
    private final BlockPos.MutableBlockPos pos;
    private final int minBuild;
    private final IBlockState[] states;
    private final int[] epochs;
    private int epoch;
    // 1122-ADAPT: upstream held the column's value in each heightmap, for ProtoChunkWrites.setInColumn.
    // A ChunkPrimer carries no heightmaps, so this is kept (reset in moveTo) but no longer fed to a writer.
    private final int[] firstAvailable;

    // 1122-ADAPT: upstream constructor was (ProtoChunk chunk, Heightmap[] heightmaps, BlockPos.MutableBlockPos pos)
    // for "an exact ProtoChunk without below-zero retrogen, with ProtoChunkWrites.bind's heightmaps". 1.12.2
    // ChunkPrimer is always exactly 256 high starting at y=0, so minBuild is 0 and the height is fixed; the
    // heightmaps argument has no counterpart and is dropped. Callers in this batch pass a plain ChunkPrimer.
    /** For an exact {@code ChunkPrimer} (height 256, minBuild 0). */
    public SurfaceColumn(ChunkPrimer chunk, BlockPos.MutableBlockPos pos) {
        this.chunk = chunk;
        this.pos = pos;
        this.minBuild = 0;
        this.states = new IBlockState[256];
        this.epochs = new int[256];
        this.firstAvailable = new int[0];
    }

    /** Vanilla's {@code pos.setX(x).setZ(z)} at the start of a column; forgets the last column. */
    public void moveTo(int x, int z) {
        // 1122-ADAPT (q-0260): 1.12.2 MutableBlockPos has no setX/setZ (1.13+); setPos
        // with the current y is the equivalent.
        this.pos.setPos(x, this.pos.getY(), z);
        this.epoch++;
        java.util.Arrays.fill(this.firstAvailable, Integer.MIN_VALUE);
    }

    // 1122-ADAPT: upstream getBlock(int y) read a LevelChunkSection of the chunk; here the primer is read
    // directly. A miss still fills the memo's whole 16-high band (upstream: the section holding y).
    public IBlockState getBlock(int y) {
        int i = y - this.minBuild;
        if (i < 0 || i >= this.states.length) {
            // 1122-ADAPT: upstream fell back to chunk.getBlockState(pos.setY(y)) (void air out of range);
            // a ChunkPrimer out-of-range read is likewise air. pos.setY keeps the call shape.
            return Blocks.AIR.getDefaultState();
        }
        if (this.epochs[i] == this.epoch) {
            return this.states[i];
        }
        int x = this.pos.getX() & 15;
        int z = this.pos.getZ() & 15;
        int base = i & ~15;
        for (int k = base; k < base + 16; k++) {
            if (this.epochs[k] != this.epoch) {
                this.states[k] = this.chunk.getBlockState(x, k, z);
                this.epochs[k] = this.epoch;
            }
        }
        return this.states[i];
    }

    public void setBlock(int y, IBlockState state) {
        // 1122-ADAPT: the chunk is its own generation height accessor upstream (no below-zero retrogen);
        // a ChunkPrimer is always its own accessor, so no condition is needed.
        int i = y - this.minBuild;
        if (i >= 0 && i < this.states.length) {
            // 1122-ADAPT: upstream ProtoChunkWrites.setInColumn(chunk, heightmaps, pos.setY(y), state,
            // firstAvailable) -- the lean generation write that also maintains the WG heightmaps. A
            // ChunkPrimer has neither heightmaps nor a post-processing mark list; the write is the primer's.
            this.chunk.setBlockState(this.pos.getX() & 15, y, this.pos.getZ() & 15, state);
            // 1122-ADAPT: upstream then marked fluid writes for post-processing (chunk.markPosForPostprocessing);
            // no counterpart on a ChunkPrimer -- fluids in a primer are plain BlockLiquid states and the
            // later Chunk build handles them. Kept visible here rather than silently dropped.
            this.states[i] = state;
            this.epochs[i] = this.epoch;
        }
    }

    @Override
    public String toString() {
        // 1122-ADAPT: upstream returned "ChunkBlockColumn " + chunk.getPos(); a primer has no ChunkPos.
        return "ChunkBlockColumn " + this.pos.getX() + "," + this.pos.getZ();
    }
}
