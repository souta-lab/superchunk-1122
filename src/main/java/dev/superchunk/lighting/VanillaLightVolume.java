package dev.superchunk.lighting;

import dev.superchunk.lithium.StateFlagCache;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;

/**
 * {@link LightVolume} over a live {@link World}, writing through vanilla's
 * own light storage ({@code World.getLightFor} / {@code setLightFor}), so
 * chunk data, save format and client sync stay exactly vanilla's.
 *
 * <p>Opacity and emission reads go through {@link StateFlagCache} when the
 * {@code lithium.blockStateFlags} feature is enabled; the cache itself
 * falls back to the direct block hook for any block that overrides the
 * position-aware hooks, so semantics are the hook's either way.
 */
public final class VanillaLightVolume implements LightVolume {

    private final World world;
    private final EnumSkyBlock type;
    private final boolean useStateFlags;
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

    public VanillaLightVolume(World world, EnumSkyBlock type, boolean useStateFlags) {
        this.world = world;
        this.type = type;
        this.useStateFlags = useStateFlags;
    }

    @Override
    public boolean isAreaLoaded(int x, int y, int z, int radius) {
        return world.isAreaLoaded(pos.setPos(x, y, z), radius, false);
    }

    @Override
    public boolean canStore(int x, int y, int z) {
        // World.setLightFor silently refuses positions outside the build
        // height, and writes into unloaded chunks do not persist either;
        // both read back as permanent boundary values (see LightVolume).
        return y >= 0 && y < 256 && world.isBlockLoaded(pos.setPos(x, y, z), false);
    }

    @Override
    public int getLight(int x, int y, int z) {
        return world.getLightFor(type, pos.setPos(x, y, z));
    }

    @Override
    public void setLight(int x, int y, int z, int value) {
        world.setLightFor(type, pos.setPos(x, y, z), value);
    }

    @Override
    public int opacity(int x, int y, int z) {
        IBlockState state = world.getBlockState(pos.setPos(x, y, z));
        if (useStateFlags) {
            return StateFlagCache.opacity(world, state, pos);
        }
        return state.getBlock().getLightOpacity(state, world, pos);
    }

    @Override
    public int emission(int x, int y, int z) {
        if (type == EnumSkyBlock.SKY) {
            return 0;
        }
        IBlockState state = world.getBlockState(pos.setPos(x, y, z));
        if (useStateFlags) {
            return StateFlagCache.emission(world, state, pos);
        }
        return state.getBlock().getLightValue(state, world, pos);
    }

    @Override
    public boolean canSeeSky(int x, int y, int z) {
        return world.canSeeSky(pos.setPos(x, y, z));
    }
}
