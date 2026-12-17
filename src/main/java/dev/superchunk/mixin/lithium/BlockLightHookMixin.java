package dev.superchunk.mixin.lithium;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.lithium.StateFlagCache;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Serves the Forge position-aware light hooks of {@link Block}
 * ({@code getLightOpacity} / {@code getLightValue} with world and pos)
 * from {@link StateFlagCache} — the query-side layer SuperChunk stacks
 * on top of Pulsar (q-superchunk-port-0262, policy of 2026-12-13).
 *
 * <p>Pulsar, the required base engine, owns light propagation: it
 * cancels the vanilla entry points ({@code World.checkLightFor},
 * {@code Chunk.checkLight}, {@code Chunk.generateSkylightMap}, …) and
 * reads opacity through its own per-state channel. This mixin does not
 * touch any of those entry points. It accelerates the hook path itself,
 * which every remaining caller goes through (the state implementation
 * delegates here, and so does any mod querying the Forge hooks): for a
 * block that does not override the position-aware hooks, the hook's
 * answer is a pure function of the block state, so it is served from
 * the per-state cache instead of re-running the delegation chain.
 *
 * <p>Semantics stay bit-exact by construction: a block that overrides
 * either hook never reaches this code at all (virtual dispatch runs
 * its override instead of {@link Block}'s implementation), and
 * {@link StateFlagCache#isCacheable} re-checks the same condition
 * before anything is served. The cached values are the hooks' own
 * (opacity on the 0..255 field scale, emission 0..15), packed by
 * {@link StateFlagCache}. Gated by the existing
 * {@code lithium.blockStateFlags} config key, which this mixin gives
 * back its production consumer (its former consumer, the q-0219 native
 * light engine's adapter, was removed with the engine in q-0239).
 *
 * <p>The targets are Forge-added methods on {@link Block}; they keep
 * these names in production (SRG) jars, hence {@code remap = false}
 * with full descriptors (the one-argument vanilla overloads of the
 * same names must not be matched).
 */
@Mixin(Block.class)
public abstract class BlockLightHookMixin {

    @Inject(
            method = "getLightOpacity(Lnet/minecraft/block/state/IBlockState;Lnet/minecraft/world/IBlockAccess;Lnet/minecraft/util/math/BlockPos;)I",
            at = @At("HEAD"), remap = false, cancellable = true, require = 1, allow = 1)
    private void superchunk$cachedLightOpacity(IBlockState state, IBlockAccess world, BlockPos pos,
                                               CallbackInfoReturnable<Integer> cir) {
        if (!SuperChunkMod.config().lithiumBlockStateFlags()) {
            return;
        }
        // Fast path: flags already resolved onto the state (the steady
        // state for every state after its first query) are served without
        // the per-class eligibility lookup. That lookup is a
        // ConcurrentHashMap.computeIfAbsent on one of the hottest paths in
        // the game (Chunk.setBlockState queries both hooks per placement);
        // paying it per call instead of per state cost ~35% of populate
        // worker CPU in the q-superchunk-port-0329 JFR audit.
        int packed = StateFlagCache.packedFlags(state);
        if (packed > 0) {
            cir.setReturnValue((packed - 1) & 0xFF);
            return;
        }
        if (packed < 0) {
            return;
        }
        if (!StateFlagCache.isCacheable(state.getBlock())) {
            return;
        }
        cir.setReturnValue(StateFlagCache.opacity(world, state, pos));
    }

    @Inject(
            method = "getLightValue(Lnet/minecraft/block/state/IBlockState;Lnet/minecraft/world/IBlockAccess;Lnet/minecraft/util/math/BlockPos;)I",
            at = @At("HEAD"), remap = false, cancellable = true, require = 1, allow = 1)
    private void superchunk$cachedLightValue(IBlockState state, IBlockAccess world, BlockPos pos,
                                             CallbackInfoReturnable<Integer> cir) {
        if (!SuperChunkMod.config().lithiumBlockStateFlags()) {
            return;
        }
        // Fast path as in superchunk$cachedLightOpacity above.
        int packed = StateFlagCache.packedFlags(state);
        if (packed > 0) {
            cir.setReturnValue(((packed - 1) >> 8) & 0xF);
            return;
        }
        if (packed < 0) {
            return;
        }
        if (!StateFlagCache.isCacheable(state.getBlock())) {
            return;
        }
        cir.setReturnValue(StateFlagCache.emission(world, state, pos));
    }
}
