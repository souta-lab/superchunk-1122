// DETACHED (2026-12-13, firing audit): unregistered from
// mixins.superchunk.worldgen-details.json. The 1.12.2 premise does not exist:
// vanilla MapGenCaves already caches the lava state in the static final
// BLK_LAVA (Blocks.LAVA.getDefaultState(), MapGenCaves line 15), so there is
// no per-call createLegacyBlock() cost to remove. The only lava
// getDefaultState() INVOKE sits in <clinit>; the wrap's remaining in-method
// site (MapGenCaves' top.getBlock().getDefaultState()) is a pass-through for
// non-lava instances by the handler's own check. On top of that, MixinExtras
// wrap annotations receive no refmap entries in this build, so the MCP-named
// INVOKE target could not match under the SRG runtime anyway (audit probe:
// zero hits). Re-register only if a real per-call lava-state site appears.
package dev.superchunk.worldgen.details.carver;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.world.gen.MapGenCaves;
import net.minecraft.world.gen.MapGenRavine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * SuperChunk: cache the lava {@link IBlockState} in the carver's replaceability probe.
 *
 * <p>Vanilla calls {@code LAVA.createLegacyBlock()} for EVERY carved block at or below
 * the lava level — a per-call {@code FluidState → LavaFluid → defaultBlockState().
 * setValue(LEVEL, …)} state-table walk that always yields the same canonical interned
 * {@link IBlockState} instance. We compute it once (via the real call, lazily) and return
 * the cached reference.
 *
 * <p>Bit-identical: block states are canonical singletons — the cached object IS the
 * per-call result (reference-equal). The probe is private in the carver, so all inheriting
 * carvers (incl. modded subclasses that don't override it) get the win; overriders are simply
 * unaffected. {@code @WrapOperation} (chains with other mods, unlike an exclusive
 * {@code @Redirect}) + {@code require = 0}. Disable with
 * {@code -Dsuperchunk.worldgen.lavaStateCache=false}.
 *
 * <p><b>1.12.2 transcription notes.</b> 1.12.2 has no {@code WorldCarver}, no {@code FluidState}
 * and no {@code createLegacyBlock()}: the lava state the carver stamps below the lava level is
 * simply {@code Blocks.LAVA.getDefaultState()} (1.12.2 blocks have no fluid-level property on the
 * placed state the way 1.21's legacy block does — the placed state IS the canonical default
 * state). The cache therefore resolves through that call, lazily, exactly once.
 */
// 1122-ADAPT: upstream wrapped INVOKE FluidState#createLegacyBlock() inside
// WorldCarver#getCarveState. The 1.12.2 successor instruction is the Blocks.LAVA
// getDefaultState() call in MapGenCaves' carve (MapGenRavine stamps no lava). The wrap below
// targets that INVOKE with require = 0; which ordinal it lands on inside the MCP-named carve
// method is not verified in this batch (no compiled 1.12.2 sources were available to check),
// and the cached-state helper is kept as the load-bearing logic either way.
@Mixin(value = {MapGenCaves.class, MapGenRavine.class})
public abstract class MixinWorldCarverLavaState {

    @Unique
    private static final boolean SUPERCHUNK$LAVA_STATE_ENABLED =
            Boolean.parseBoolean(System.getProperty("superchunk.worldgen.lavaStateCache", "true"));

    @Unique
    private static volatile IBlockState superchunk$lavaLegacyBlock;

    /**
     * The cached lava state: computed once via the real call, then the canonical singleton.
     * Kept as a standalone helper so the cache logic exists (and is correct) whether or not the
     * wrap below lands on the intended instruction.
     */
    @Unique
    private static IBlockState superchunk$cachedLavaState() {
        IBlockState s = superchunk$lavaLegacyBlock;
        if (s == null) {
            // 1122-ADAPT: FluidState.createLegacyBlock() -> Blocks.LAVA.getDefaultState().
            s = Blocks.LAVA.getDefaultState();
            superchunk$lavaLegacyBlock = s;
        }
        return s;
    }

    @WrapOperation(
            method = "*",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/block/Block;getDefaultState()Lnet/minecraft/block/state/IBlockState;",
                    ordinal = 0),
            require = 0)
    private IBlockState superchunk$cachedLava(net.minecraft.block.Block instance, Operation<IBlockState> original) {
        // 1122-ADAPT: upstream's target (FluidState#createLegacyBlock on the lava fluid) was
        // lava-specific by construction; the 1.12.2 getDefaultState() INVOKE is not, so the
        // instance check is load-bearing here — only the lava block's state goes through the cache.
        if (!SUPERCHUNK$LAVA_STATE_ENABLED || instance != Blocks.LAVA) {
            return original.call(instance);
        }
        IBlockState s = superchunk$lavaLegacyBlock;
        if (s == null) {
            s = original.call(instance);
            superchunk$lavaLegacyBlock = s;
        }
        return s;
    }
}
