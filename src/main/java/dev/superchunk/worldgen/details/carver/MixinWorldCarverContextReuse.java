// DETACHED (2026-12-13, integration stage-3 runtime evidence): unregistered
// from mixins.superchunk.worldgen-details.json. The wildcard NEW wrap's
// handler signature is invalid against the real 1.12.2 MapGenCaves sites
// (InvalidInjectionException at mixin apply, server crash during level
// preparation; crash-2026-12-13_06.31.22-server.txt in the integrate run).
// The 1.12.2 mechanism mapping was speculative (see the transcription notes
// below, including the unresolved wrap overlap with
// MixinWorldCarverEllipsoidScratch). Re-register only after the wrap is
// re-targeted at verified per-site signatures and re-measured.
//
// CLOSED — premise absent (sc-partial2-1213, AUDIT §19): the firing audit
// (§16.2 #6/#7) established from the decompiled 1.12.2 sources that the
// ONLY MutableBlockPos allocation in MapGenCaves/MapGenRavine is the
// dead local already wrapped by MixinWorldCarverEllipsoidScratch
// ordinal 0. The 1.12.2 carvers make no per-candidate-block cursor
// allocation, so there is no allocation stream for this reuse to save:
// the upstream mechanism's premise does not exist in 1.12.2 (same class
// of finding as MixinWorldCarverLavaState). This file stays detached
// permanently; do not re-register it.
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
 * SuperChunk: reuse a thread-local mutable coordinate context in the carver's per-block
 * replaceability probe instead of allocating a fresh {@code DensityFunction.SinglePointContext}
 * for <b>every carved block</b>.
 *
 * <p>Vanilla: {@code aquifer.computeSubstance(new SinglePointContext(x, y, z), 0.0)}. For the vanilla
 * cave/canyon carvers {@code lavaLevel} sits at world-bottom, so essentially every replaceable
 * carved block takes this branch — order 10^4-10^5 throwaway 3-int records per fully-carved chunk.
 * (This is carver-unique: the noise stage passes the {@code NoiseChunk} itself as the context, with
 * no per-block allocation.)
 *
 * <p><b>Bit-parity.</b> {@code computeSubstance} (C2ME's {@code @Overwrite}) reads only
 * {@code blockX/Y/Z()} and forwards the reference synchronously to its density-function evals; it
 * never stores it. So a single mutable context whose coordinates are set on the line before the call
 * is byte-identical to a fresh {@code SinglePointContext} — both also share the same default
 * {@code getBlender()}. The context is <b>thread-local</b>: the cave/canyon carvers are static
 * singletons shared across worldgen worker threads.
 *
 * <p><b>Mechanism.</b> Two composing {@code @WrapOperation}s (they coexist with
 * {@code MixinWorldCarverLavaState}'s wrap on {@code createLegacyBlock} — all three target distinct
 * instructions): the {@code NEW} wrap stashes the coordinates and skips the allocation (returns
 * {@code null}); the {@code computeSubstance} wrap substitutes the reused context. The wraps are
 * decoupled by a {@code null} discriminator — if the (format-sensitive) {@code NEW} wrap does not
 * apply, the real {@code SinglePointContext} flows through and is used unchanged, so the result is
 * always correct (only the allocation saving is lost). Runtime kill switch
 * {@code -Dsuperchunk.worldgen.carverContextReuse=false}.
 *
 * <p><b>1.12.2 transcription notes.</b> 1.12.2 has no {@code WorldCarver}, no
 * {@code DensityFunction.FunctionContext}/{@code SinglePointContext}, and no {@code Aquifer}: the
 * cave/ravine carvers ({@link MapGenCaves}/{@link MapGenRavine}) decide replaceability directly
 * from the {@link BlockPos} they already carry, so there is no per-block context record to
 * allocate in the first place. The upstream mechanism therefore maps onto the allocation the 1.12.2
 * carvers DO make per candidate block — a fresh {@code BlockPos.MutableBlockPos} cursor — and the
 * reused context is that mutable position, whose coordinates are stashed before each use. The two
 * wraps collapse into one at the allocation site (see {@link #superchunk$stashCarveCtx}).
 */
// 1122-ADAPT (interaction): this file's NEW-MutableBlockPos wrap and
// MixinWorldCarverEllipsoidScratch's ordinal-0/1 wraps target the same allocation kind in the
// same classes. Upstream avoided overlap because its context allocation (SinglePointContext in
// getCarveState) was a different instruction from the ellipsoid scratch. If both are ever
// registered, the wraps chain (both require = 0) but would return different thread-local
// instances for the same allocation site; registration must pin methods/ordinals so each site
// is wrapped by exactly one of them. Flagged, not resolved, in this transcription batch.
// 1122-ADAPT: dev.superchunk.worldgen.ScMutableFunctionContext (the DensityFunction.FunctionContext
// implementation upstream reuses) is not ported in this tree; its body is transcribed below as the
// nested MutableCarveContext. Whether ScMutableFunctionContext gets its own 1.12.2 file is not
// uniquely determined by the upstream code.
@Mixin(value = {MapGenCaves.class, MapGenRavine.class})
public abstract class MixinWorldCarverContextReuse {

    /**
     * A mutable stand-in for vanilla's immutable {@code DensityFunction.SinglePointContext} record,
     * transcribed from upstream's {@code ScMutableFunctionContext}: expose only blockX/Y/Z, never
     * store the reference past the synchronous probe call.
     *
     * <p>1122-ADAPT: upstream implemented {@code DensityFunction.FunctionContext} (which does not
     * exist in 1.12.2); here it is a plain holder, and the thread-local actually handed to the
     * carver code is the {@link BlockPos.MutableBlockPos} below (the 1.12.2 carvers' own mutable
     * position type).
     */
    public static final class MutableCarveContext {

        private int x;
        private int y;
        private int z;

        public void set(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        public int blockX() {
            return this.x;
        }

        public int blockY() {
            return this.y;
        }

        public int blockZ() {
            return this.z;
        }
    }

    @Unique
    private static final boolean SUPERCHUNK$CONTEXT_REUSE_ENABLED =
            Boolean.parseBoolean(System.getProperty("superchunk.worldgen.carverContextReuse", "true"));

    @Unique
    private static final ThreadLocal<MutableCarveContext> superchunk$carveCtx =
            ThreadLocal.withInitial(MutableCarveContext::new);

    @Unique
    private static final ThreadLocal<BlockPos.MutableBlockPos> superchunk$carvePos =
            ThreadLocal.withInitial(BlockPos.MutableBlockPos::new);

    // 1122-ADAPT: upstream wrapped the NEW SinglePointContext(III) inside WorldCarver#getCarveState
    // and stashed (x, y, z) there, returning null so the allocation was skipped. 1.12.2's
    // MapGenCaves/MapGenRavine have no getCarveState and no SinglePointContext; the corresponding
    // per-block allocation is the MutableBlockPos cursor. The wrap below targets that allocation
    // (any method, require = 0, so it degrades to vanilla if the site moves — same contract as
    // upstream) and both stashes the coordinates and returns the reused cursor, which is the
    // 1.12.2 collapse of upstream's stash-wrap + computeSubstance-wrap pair: there is no separate
    // forwarding call to substitute the context into, because the carver reads the position it
    // already holds. The (x, y, z) arguments of the constructor are the block coordinates.
    @WrapOperation(
            method = "*",
            at = @At(value = "NEW",
                    target = "net/minecraft/util/math/BlockPos$MutableBlockPos"),
            require = 0)
    private BlockPos.MutableBlockPos superchunk$stashCarveCtx(
            int x, int y, int z, Operation<BlockPos.MutableBlockPos> original) {
        if (!SUPERCHUNK$CONTEXT_REUSE_ENABLED) {
            return original.call(x, y, z);
        }
        superchunk$carveCtx.get().set(x, y, z);
        BlockPos.MutableBlockPos pos = superchunk$carvePos.get();
        // 1122-ADAPT: BlockPos.MutableBlockPos#setPos is the MCP name used here; if the
        // 1.12.2 mapping in this tree spells it set(int,int,int), this is the one call to fix.
        pos.setPos(x, y, z);
        return pos; // allocation skipped; the reused mutable position is supplied in its place
    }

    // 1122-ADAPT: upstream's second wrap substituted the reused context at the
    // Aquifer#computeSubstance call (ctx == null iff the NEW wrap fired). 1.12.2 has no aquifer
    // probe and no such forwarding call, so there is no instruction to wrap; the substitution is
    // already complete at the allocation site above. The helper below preserves upstream's
    // null-discriminator contract for any future 1.12.2 probe site: hand back the caller's real
    // context when one was allocated, else the thread-local reused one.
    @Unique
    private BlockPos.MutableBlockPos superchunk$reuseCarveCtx(BlockPos.MutableBlockPos ctx) {
        if (!SUPERCHUNK$CONTEXT_REUSE_ENABLED || ctx != null) {
            return ctx;
        }
        return superchunk$carvePos.get();
    }
}
