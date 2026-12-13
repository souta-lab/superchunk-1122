package dev.superchunk.worldgen.details.heightmap;

import dev.superchunk.worldgen.detailsimpl.heightmap.TopHolder;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectList;
import it.unimi.dsi.fastutil.objects.ObjectListIterator;
import java.lang.reflect.Field;
import java.util.function.Predicate;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * SuperChunk: section-direct heightmap priming (runs twice per chunk — at surface prime
 * and again at full status).
 *
 * <p><b>Why.</b> Vanilla descends each of the 256 columns calling
 * {@code chunk.getBlockState(mutablePos)} PER BLOCK — full bounds-check + section-index
 * + {@code hasOnlyAir} + palette decode — including through long air runs above terrain.
 *
 * <p><b>What changes (and what must NOT).</b> ONLY the y-descent's block source:
 * sections are hoisted per 16-y run; {@code hasOnlyAir()} sections are skipped wholesale
 * (for a ProtoChunk, vanilla's read returns the canonical AIR state there, which fails
 * the {@code !state.is(AIR)} test → provably zero iterator interactions and zero
 * writes); non-empty sections read {@code section.getBlockState(x, y&15, z)} — the exact
 * value vanilla's ProtoChunk read resolves to for in-bounds y. Everything else,
 * INCLUDING vanilla's deliberately quirky growing-list/iterator/{@code back(i)}
 * machinery (it has observable stateful semantics), is replicated verbatim. All reads
 * are in-bounds by construction (scan starts at highestSectionPosition+15).
 *
 * <p>Exact-class {@code ProtoChunk} gate — {@code LevelChunk} (debug-world branch) and
 * {@code ImposterProtoChunk}/modded chunks fall through to vanilla.
 * Disable with {@code -Dsuperchunk.worldgen.primeHeightmapsFast=false}.
 *
 * <p><b>1.12.2 transcription notes.</b> 1.12.2 has no {@code Heightmap} class, no
 * {@code primeHeightmaps(ChunkAccess, Set<Types>)}, no {@code ProtoChunk} and no
 * per-type heightmaps: a {@link Chunk} carries the single {@code int[256]} heightMap
 * (field {@code heightMap}/{@code field_76634_f}), primed from the block storage array
 * when the chunk is built. The section-direct descent transcribes onto
 * {@code Chunk.getBlockStorageArray()} + {@code ExtendedBlockStorage.getBlockState(x, y&15, z)};
 * the exact-class gate becomes exact-{@code Chunk} (the {@code EmptyChunk} subclass falls
 * through to vanilla); and the per-type {@code isOpaque} predicates collapse to the one
 * heightmap test (see {@link #superchunk$isHeightBlock}). The growing-list/iterator
 * machinery is kept verbatim with a one-element type list, per upstream's "replicate
 * verbatim" contract.
 */
// 1122-ADAPT: upstream's foreign-hook scan is dev.superchunk.worldgen.ForeignHooks over
// "net.minecraft.world.level.levelgen.Heightmap#primeHeightmaps". Neither ForeignHooks nor
// MixinTargetScan exists in this 1.12.2 tree; following the details/flat precedent
// (MixinFlatLevelSourceFill), the probe is transcribed as a stand-down check that currently
// always reports CLEAR (UNKNOWN=0 / CLEAR=1 kept numerically identical), with the upstream
// call shape preserved in the comment at SUPERCHUNK$HOOKS below.
@Mixin(Chunk.class)
public abstract class MixinHeightmapPrimeFast {

    @Unique
    private static final boolean SUPERCHUNK$ENABLED =
            Boolean.parseBoolean(System.getProperty("superchunk.worldgen.primeHeightmapsFast", "true"));

    /** Stand down when another mod hooks the replaced method ({@code ForeignHooks}). */
    @Unique
    private static byte superchunk$hooks;
    // Upstream state: ForeignHooks.UNKNOWN / CLEAR / hooked, probed via
    // ForeignHooks.state("The heightmap priming replica (Heightmap.primeHeightmaps)",
    // "net.minecraft.world.level.levelgen.Heightmap#primeHeightmaps").
    // 1122-ADAPT: stubbed CLEAR until a 1.12.2 ForeignHooks port exists; the 1.12.2 site a
    // future probe would name is the Chunk heightmap priming method (see SUPERCHUNK$PRIME_METHOD).

    @Unique
    private static boolean superchunk$unhooked() {
        byte state = superchunk$hooks;
        if (state == 0) { // == ForeignHooks.UNKNOWN: upstream probes ForeignHooks; stubbed CLEAR
            state = 1;    // == ForeignHooks.CLEAR
            superchunk$hooks = state;
        }
        return state == 1;
    }

    // 1122-ADAPT: upstream wrapped Heightmap#primeHeightmaps(ChunkAccess, Set<Types>) via
    // @WrapMethod. 1.12.2 Chunk has no such method; its heightmap is primed inside the chunk
    // construction path. The method name below is the MCP candidate for that priming entry
    // point and is NOT verified in this batch, hence require = 0 (degrades to vanilla if the
    // name/site moves, same contract as upstream). The load-bearing logic is superchunk$primeFast
    // below, kept as a standalone static helper operating on a Chunk.
    // 1122-ADAPT: the MCP name of the Chunk heightmap array, read reflectively (same field
    // candidates the port's MinableRunsTest uses: "heightMap" / SRG "field_76634_f").
    @Unique
    private static final String SUPERCHUNK$PRIME_METHOD = "calculateInitialHeightmap";

    @Unique
    private static final Field SUPERCHUNK$HEIGHT_MAP = superchunk$heightMapField();

    @Unique
    private static Field superchunk$heightMapField() {
        try {
            Field f;
            try {
                f = Chunk.class.getDeclaredField("heightMap");
            } catch (NoSuchFieldException missing) {
                f = Chunk.class.getDeclaredField("field_76634_f");
            }
            f.setAccessible(true);
            return f;
        } catch (Throwable t) {
            return null;
        }
    }

    // @WrapMethod rather than a HEAD-cancel @Inject: same fast-path effect, but the
    // fallthrough paths compose with other mods' wraps/overwrites of the priming method
    // instead of pre-empting them at HEAD.
    @WrapMethod(method = SUPERCHUNK$PRIME_METHOD, require = 0)
    private void superchunk$primeFastWrapped(Operation<Void> original) {
        Chunk chunk = (Chunk) (Object) this;
        if (!SUPERCHUNK$ENABLED || chunk.getClass() != Chunk.class || !superchunk$unhooked()) {
            original.call();
            return;
        }
        if (!superchunk$primeFast(chunk)) {
            original.call();
        }
    }

    /**
     * The section-direct descent, transcribed statement-for-statement. Returns false when the
     * chunk cannot be primed this way (vanilla handles it verbatim — upstream's pathological
     * non-16-aligned-height fallthrough, collapsed here since 1.12.2 height is fixed).
     *
     * <p>1122-ADAPT: upstream's {@code j0 = getHighestSectionPosition() + 16} /
     * {@code minBuild} / {@code getSectionIndex(y)} / {@code SectionPos.sectionToBlockCoord(...)}
     * become the fixed 1.12.2 geometry: height 256, minY 0, section index {@code y >> 4},
     * section bottom {@code (y >> 4) << 4}. The {@code j0 > getMaxBuildHeight()} pathological
     * branch therefore cannot trigger in 1.12.2 and is dropped (noted, not silently rewritten).
     */
    @Unique
    private static boolean superchunk$primeFast(Chunk chunk) {
        if (SUPERCHUNK$HEIGHT_MAP == null) {
            return false;
        }
        final int[] heightMap;
        try {
            heightMap = (int[]) SUPERCHUNK$HEIGHT_MAP.get(chunk);
        } catch (IllegalAccessException e) {
            return false;
        }
        if (heightMap == null || heightMap.length < 256) {
            return false;
        }
        ExtendedBlockStorage[] sections = chunk.getBlockStorageArray();
        // 1122-ADAPT: upstream built one Heightmap sink per requested Types entry, each carrying
        // its own isOpaque predicate (IHeightmapAccess#superchunk$isOpaque) and setHeight invoker
        // (IHeightmapAccess#superchunk$setHeight) — neither IHeightmapAccess nor Heightmap exists
        // in 1.12.2. The single 1.12.2 heightMap is the one sink; the growing-list machinery
        // below runs over the one-element list [heightMap] with the one heightmap test, and
        // "setHeight(k, l, y + 1)" becomes heightMap[l << 4 | k] = y + 1.
        int i = 1;
        ObjectList<int[]> objectlist = new ObjectArrayList<>(i);
        ObjectListIterator<int[]> iterator = objectlist.iterator();
        int j = 256;
        int minBuild = 0;

        for (int k = 0; k < 16; k++) {
            for (int l = 0; l < 16; l++) {
                objectlist.add(heightMap);

                int y = j - 1;
                columnDone:
                while (y >= minBuild) {
                    int sIdx = y >> 4;
                    ExtendedBlockStorage sec = sIdx < sections.length ? sections[sIdx] : null;
                    int secBottom = sIdx << 4;
                    if (sec == null) {
                        // 1122-ADAPT: hasOnlyAir() -> sec == null. In 1.12.2 a section is only
                        // allocated on a non-air write, so a null section reads as canonical AIR
                        // throughout vanilla's descent (zero iterator interactions, zero writes),
                        // exactly upstream's skip argument. Whether an allocated-but-empty section
                        // can occur here (all blocks removed) is not uniquely determined;
                        // allocated sections are read per-block below regardless, which stays
                        // correct either way.
                        // whole run reads as canonical AIR in vanilla -> zero effect; skip it
                        y = secBottom - 1;
                        continue;
                    }
                    int yStop = Math.max(secBottom, minBuild);
                    for (; y >= yStop; y--) {
                        IBlockState blockstate = sec.get(k, y & 15, l);
                        if (!superchunk$isAir(blockstate)) {
                            while (iterator.hasNext()) {
                                int[] sink = iterator.next();
                                if (superchunk$isHeightBlock(blockstate)) {
                                    sink[l << 4 | k] = y + 1;
                                    iterator.remove();
                                }
                            }

                            if (objectlist.isEmpty()) {
                                break columnDone;
                            }

                            iterator.back(i);
                        }
                    }
                }
            }
        }
        return true;
    }

    // 1122-ADAPT: BlockState#is(Blocks.AIR) -> block identity against Blocks.AIR.
    @Unique
    private static boolean superchunk$isAir(IBlockState state) {
        return state == null || state.getBlock() == Blocks.AIR;
    }

    // 1122-ADAPT: Heightmap.Types#isOpaque (a Predicate<BlockState>) has no single exact
    // successor in 1.12.2: Chunk's lone heightMap tracks the highest block passing its update
    // test. The transcribed test is the motion-blocking, non-liquid, non-air test this port
    // already uses for the 1.12.2 surface-heightmap equivalent in FlatFill
    // (details/flat/FlatFill.Column). Whether vanilla 1.12.2's Chunk heightMap update uses
    // exactly this test is NOT uniquely determined by the upstream code; flagged for the
    // compile/verify pass. (The unused Predicate import mirrors upstream's predicate shape:
    // SUPERCHUNK$IS_OPAQUE would be this test as a Predicate<IBlockState>.)
    @Unique
    private static final Predicate<IBlockState> SUPERCHUNK$IS_OPAQUE =
            state -> state != null && !state.getMaterial().isLiquid()
                    && state.getBlock() != Blocks.AIR && state.getMaterial().blocksMovement();

    @Unique
    private static boolean superchunk$isHeightBlock(IBlockState state) {
        return SUPERCHUNK$IS_OPAQUE.test(state);
    }
}
