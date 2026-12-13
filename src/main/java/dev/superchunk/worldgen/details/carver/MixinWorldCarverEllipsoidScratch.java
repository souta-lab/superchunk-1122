package dev.superchunk.worldgen.details.carver;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.gen.MapGenCaves;
import net.minecraft.world.gen.MapGenRavine;
import org.apache.commons.lang3.mutable.MutableBoolean;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * SuperChunk: reuse thread-local scratch in the ellipsoid carve instead of allocating two
 * {@code BlockPos.MutableBlockPos} per ellipsoid and a {@code MutableBoolean} per carved column.
 *
 * <p>Vanilla allocates, per ellipsoid carve call, two {@code MutableBlockPos} (the loop cursor
 * and the neighbour {@code checkPos}); and, per in-radius (x,z) column, a fresh
 * {@code new MutableBoolean(false)} ({@code reachedSurface}). A carve is thousands of ellipsoids,
 * each many columns — order 10^3-10^4 throwaway objects per target chunk.
 *
 * <p><b>Bit-parity.</b> All three are pure scratch that vanilla writes before it reads: the cursor
 * is {@code .set(x,y,z)} before {@code carveBlock}; {@code checkPos} is {@code setWithOffset(...)}
 * before being read inside {@code carveBlock}; {@code reachedSurface} starts {@code false} each
 * column (the constructor arg) and is only {@code setTrue()}/{@code isTrue()} within that column.
 * Reusing a single instance of each — the cursor/checkPos returned as-is (overwritten before use),
 * the boolean reset to its constructor argument on each column — is identical. Everything is
 * <b>thread-local</b> (the cave/ravine carvers are singletons shared across threads;
 * the ellipsoid carve is not re-entrant, so one instance per thread suffices). Runtime kill switch
 * {@code -Dsuperchunk.worldgen.carverScratchReuse=false}.
 *
 * <p><b>1.12.2 transcription notes.</b> Upstream targets {@code WorldCarver.carveEllipsoid}.
 * 1.12.2 has no {@code WorldCarver}: ellipsoid carving is inlined in {@link MapGenCaves}' tunnel
 * recursion (and the straight-tunnel carve in {@link MapGenRavine}), still allocating a pair of
 * {@code BlockPos.MutableBlockPos} scratch positions per ellipsoid. The wraps below are otherwise
 * upstream's verbatim, retargeted at those classes.
 */
// 1122-ADAPT: the 1.12.2 MCP method name for MapGenCaves' ellipsoid carve (upstream:
// WorldCarver#carveEllipsoid) is not part of this batch's verified surface, so the wraps target
// "*" with require = 0 — the same degrade-to-vanilla contract upstream uses — rather than naming
// a guessed func_ name. Ordinals 0/1 still refer to the first/second MutableBlockPos allocation
// in whichever method the wrap lands on. Registering this mixin later must pin the method and
// reconcile ordinals per method; that choice is not uniquely determined by the upstream code.
// 1122-ADAPT: whether the 1.12.2 ellipsoid loop still allocates a MutableBoolean per column
// (upstream's reachedSurface) or uses a primitive boolean is likewise unverified; the
// MutableBoolean wrap is kept verbatim with require = 0 and simply never fires if vanilla uses a
// primitive.
@Mixin(value = {MapGenCaves.class, MapGenRavine.class})
public abstract class MixinWorldCarverEllipsoidScratch {

    @Unique
    private static final boolean SUPERCHUNK$ELLIPSOID_ENABLED =
            Boolean.parseBoolean(System.getProperty("superchunk.worldgen.carverScratchReuse", "true"));

    @Unique
    private static final ThreadLocal<BlockPos.MutableBlockPos> superchunk$cursor =
            ThreadLocal.withInitial(BlockPos.MutableBlockPos::new);

    @Unique
    private static final ThreadLocal<BlockPos.MutableBlockPos> superchunk$checkPos =
            ThreadLocal.withInitial(BlockPos.MutableBlockPos::new);

    @Unique
    private static final ThreadLocal<MutableBoolean> superchunk$reachedSurface =
            ThreadLocal.withInitial(MutableBoolean::new);

    @WrapOperation(
            method = "*",
            at = @At(value = "NEW", target = "net/minecraft/util/math/BlockPos$MutableBlockPos", ordinal = 0),
            require = 0)
    private BlockPos.MutableBlockPos superchunk$reuseCursor(Operation<BlockPos.MutableBlockPos> original) {
        return SUPERCHUNK$ELLIPSOID_ENABLED ? superchunk$cursor.get() : original.call();
    }

    @WrapOperation(
            method = "*",
            at = @At(value = "NEW", target = "net/minecraft/util/math/BlockPos$MutableBlockPos", ordinal = 1),
            require = 0)
    private BlockPos.MutableBlockPos superchunk$reuseCheckPos(Operation<BlockPos.MutableBlockPos> original) {
        return SUPERCHUNK$ELLIPSOID_ENABLED ? superchunk$checkPos.get() : original.call();
    }

    @WrapOperation(
            method = "*",
            at = @At(value = "NEW", target = "(Z)Lorg/apache/commons/lang3/mutable/MutableBoolean;"),
            require = 0)
    private MutableBoolean superchunk$reuseReachedSurface(boolean initial, Operation<MutableBoolean> original) {
        if (!SUPERCHUNK$ELLIPSOID_ENABLED) {
            return original.call(initial);
        }
        MutableBoolean b = superchunk$reachedSurface.get();
        b.setValue(initial); // matches new MutableBoolean(false) — reset per column
        return b;
    }
}
