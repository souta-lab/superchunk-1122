package dev.superchunk.worldgen.details.carver;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.gen.MapGenCaves;
import net.minecraft.world.gen.MapGenRavine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * SuperChunk: reuse a thread-local scratch in the ellipsoid carve instead of allocating
 * a {@code BlockPos.MutableBlockPos} per ellipsoid.
 *
 * <p><b>1.12.2 reality (firing audit, 2026-12-13).</b> The upstream premise — two
 * MutableBlockPos allocations plus a per-column MutableBoolean per ellipsoid — does not
 * exist in 1.12.2. Across {@link MapGenCaves} and {@link MapGenRavine} there is exactly
 * ONE {@code new BlockPos.MutableBlockPos()} (MapGenCaves' tunnel carve), no second
 * allocation, and no MutableBoolean anywhere (the carve uses primitive booleans). The
 * ordinal-1 and MutableBoolean wraps therefore had no site to land on and were removed
 * in the audit. The single allocation that does exist is, in vanilla, a dead local
 * (assigned, never read); substituting the thread-local instance is behaviourally
 * identical and saves that one allocation per ellipsoid. Everything is
 * <b>thread-local</b> (the cave/ravine carvers are singletons shared across threads).
 * Runtime kill switch {@code -Dsuperchunk.worldgen.carverScratchReuse=false}.
 */
// 1122-ADAPT: the wrap targets "*" with require = 0 (the degrade-to-vanilla contract):
// the single MutableBlockPos allocation site lives in MapGenCaves' tunnel carve; the
// firing audit (2026-12-13) verified against the decompiled 1.12.2 sources that no
// second allocation and no MutableBoolean site exists in either target class.
@Mixin(value = {MapGenCaves.class, MapGenRavine.class})
public abstract class MixinWorldCarverEllipsoidScratch {

    @Unique
    private static final boolean SUPERCHUNK$ELLIPSOID_ENABLED =
            Boolean.parseBoolean(System.getProperty("superchunk.worldgen.carverScratchReuse", "true"));

    @Unique
    private static final ThreadLocal<BlockPos.MutableBlockPos> superchunk$cursor =
            ThreadLocal.withInitial(BlockPos.MutableBlockPos::new);

    @WrapOperation(
            method = "*",
            at = @At(value = "NEW", target = "net/minecraft/util/math/BlockPos$MutableBlockPos", ordinal = 0),
            require = 0)
    private BlockPos.MutableBlockPos superchunk$reuseCursor(Operation<BlockPos.MutableBlockPos> original) {
        return SUPERCHUNK$ELLIPSOID_ENABLED ? superchunk$cursor.get() : original.call();
    }
}
