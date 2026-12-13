package dev.superchunk.worldgen.details.heightmap;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * SuperChunk: section-direct heightmap priming inside 1.12.2
 * {@code Chunk#generateSkylightMap}.
 *
 * <p><b>Why.</b> {@code generateSkylightMap} is the universal priming entry point —
 * every generated chunk runs it (all four vanilla generators call it), and its first
 * phase descends each of the 256 columns calling {@code getBlockLightOpacity(x, y, z)}
 * per block from the top filled segment down: a full {@code getBlockState} (bounds
 * check + section index + palette decode) per step, including through long air runs.
 *
 * <p><b>What changes (and what must NOT).</b> Only the descent's traversal shape:
 * sections that are absent ({@code null} storage) or empty ({@code isEmpty()}, i.e.
 * blockRefCount == 0, hence all-air) are skipped wholesale — every block in them reads
 * as canonical AIR, whose light opacity is 0, so vanilla's per-block test cannot stop
 * there: skipping is bit-exact. Inside a non-empty section the descent calls the
 * shadowed vanilla {@code getBlockLightOpacity(int, int, int)} per block, so the test
 * itself (including its not-yet-loaded {@code getLightOpacity()} branch) is vanilla's
 * own. The skylight fill that follows the descent in the same method is replicated
 * statement-for-statement (same loop shape, same {@code setSkyLight} /
 * {@code notifyLightSet} calls), as are the {@code precipitationHeightMap = -999}
 * reset, the {@code heightMapMinimum} tracking and the final {@code dirty = true}.
 *
 * <p>Exact-class {@code Chunk} gate: subclasses (e.g. {@code EmptyChunk}) fall through
 * to vanilla, as do debug worlds ({@code DEBUG_ALL_BLOCK_STATES} makes
 * {@code getBlockState} synthesize states instead of reading the storage arrays, which
 * the section-direct reads bypass).
 * Disable with {@code -Dsuperchunk.worldgen.primeHeightmapsFast=false};
 * cross-check the fast descent against vanilla's on every call (fast path computed
 * into scratch, vanilla left to run, results compared) with
 * {@code -Dsuperchunk.worldgen.primeHeightmapsFast.verify=true}.
 *
 * <p><b>Firing-audit note (2026-12-13).</b> This unit went through two dead forms
 * before this one. (1) The original transcription wrapped a method named
 * {@code calculateInitialHeightmap} via MixinExtras {@code @WrapMethod}: that method
 * does not exist in 1.12.2 and wrap annotations receive no refmap entries in this
 * build, so it could never fire. (2) A conversion to {@code Chunk#generateHeightMap}
 * (the {@code onLoad} priming method) applied cleanly but still never fired on a
 * dedicated server across fresh-generation and disk-reload boots — that method is
 * {@code @SideOnly(Side.CLIENT)} and does not execute in the dedicated-server
 * environment. {@code generateSkylightMap} is the seat that actually runs on both
 * sides, so the fast descent lives here now, with a first-fire log line so a future
 * silent death is visible in the boot log.
 *
 * <p><b>Lighting-engine stand-down.</b> In the production co-load this hook still
 * does not run — deliberately. Pulsar (a hard dependency, q-superchunk-port-0239)
 * owns {@code generateSkylightMap}: its {@code MixinChunkVanillaLighting} performs
 * the method's whole job, heightmap descent included, in a HEAD cancellable inject
 * and cancels, and later same-priority callbacks never execute (verified against
 * the Pulsar 0.7.7-beta jar and the audit's co-load runs, where this mixin applied
 * but its handler was never reached). {@code SuperChunkMixinPlugin} therefore
 * stands this mixin down whenever an external lighting engine (Pulsar / Alfheim /
 * Phosphor / Hesperus) is present, the same rule as {@code ChunkFastBuilderMixin}.
 * The hook is live — and was verify-proven bit-exact — in lighting-engine-free
 * configurations only. Audit §16 classifies the unit accordingly.
 */
@Mixin(Chunk.class)
public abstract class MixinHeightmapPrimeFast {

    @Unique
    private static final Logger SUPERCHUNK$LOGGER = LogManager.getLogger("SuperChunk-Worldgen");

    @Unique
    private static final boolean SUPERCHUNK$ENABLED =
            Boolean.parseBoolean(System.getProperty("superchunk.worldgen.primeHeightmapsFast", "true"));

    @Unique
    private static final boolean SUPERCHUNK$VERIFY =
            Boolean.parseBoolean(System.getProperty("superchunk.worldgen.primeHeightmapsFast.verify", "false"));

    @Unique
    private static final AtomicBoolean SUPERCHUNK$LOGGED = new AtomicBoolean();

    @Unique
    private static final AtomicLong SUPERCHUNK$CHECKS = new AtomicLong();

    @Unique
    private static final AtomicLong SUPERCHUNK$BAD = new AtomicLong();

    @Shadow
    private int[] heightMap;

    @Shadow
    private int[] precipitationHeightMap;

    @Shadow
    private int heightMapMinimum;

    @Shadow
    private boolean dirty;

    @Shadow
    private World world;

    @Shadow
    private ExtendedBlockStorage[] storageArrays;

    @Shadow
    public int x;

    @Shadow
    public int z;

    @Shadow
    public abstract int getTopFilledSegment();

    @Shadow
    private int getBlockLightOpacity(int x, int y, int z) {
        throw new AssertionError();
    }

    /** Verify-mode scratch: the fast descent's result for the in-flight call. */
    @Unique
    private int[] superchunk$verifyHeights;

    @Unique
    private int superchunk$verifyMin;

    @Unique
    private boolean superchunk$verifyArmed;

    @Unique
    private boolean superchunk$eligible() {
        if (!SUPERCHUNK$ENABLED) {
            return false;
        }
        if (((Chunk) (Object) this).getClass() != Chunk.class) {
            return false; // exact-class gate: subclasses keep vanilla
        }
        return this.world != null && this.world.getWorldType() != WorldType.DEBUG_ALL_BLOCK_STATES;
    }

    /**
     * The section-direct descent. Writes (or, when {@code out} is non-null, records)
     * the height each column's descent lands on: {@code out[k << 4 | j]} receives
     * {@code found + 1} for hit columns and stays 0 for no-hit columns. Returns the
     * resulting heightMapMinimum (Integer.MAX_VALUE when nothing was hit).
     */
    @Unique
    private int superchunk$descend(int top, int[] out) {
        int min = Integer.MAX_VALUE;
        for (int j = 0; j < 16; ++j) {
            for (int k = 0; k < 16; ++k) {
                int found = -1;
                for (int s = (top - 1) >> 4; s >= 0; --s) {
                    ExtendedBlockStorage sec = this.storageArrays[s];
                    if (sec == null || sec.isEmpty()) {
                        continue; // all-air run: vanilla's opacity test cannot stop here
                    }
                    int yTop = Math.min(top, (s << 4) + 16) - 1;
                    int yBot = s << 4;
                    for (int y = yTop; y >= yBot; --y) {
                        if (this.getBlockLightOpacity(j, y, k) != 0) {
                            found = y;
                            break;
                        }
                    }
                    if (found >= 0) {
                        break;
                    }
                }
                if (found >= 0) {
                    int l = found + 1;
                    if (out != null) {
                        out[k << 4 | j] = l;
                    } else {
                        this.heightMap[k << 4 | j] = l;
                    }
                    if (l < min) {
                        min = l;
                    }
                }
            }
        }
        return min;
    }

    @Inject(method = "generateSkylightMap", at = @At("HEAD"), cancellable = true, require = 0)
    private void superchunk$primeFast(CallbackInfo ci) {
        if (!superchunk$eligible()) {
            return; // vanilla runs
        }
        if (SUPERCHUNK$LOGGED.compareAndSet(false, true)) {
            SUPERCHUNK$LOGGER.info("[primefast] section-direct heightmap priming active (verify={})",
                    SUPERCHUNK$VERIFY);
        }
        final int top = this.getTopFilledSegment() + 16;

        if (SUPERCHUNK$VERIFY) {
            // Observational: compute the fast descent into scratch, let vanilla run,
            // and compare in the RETURN handler. Nothing is written here.
            if (this.superchunk$verifyHeights == null) {
                this.superchunk$verifyHeights = new int[256];
            } else {
                java.util.Arrays.fill(this.superchunk$verifyHeights, 0);
            }
            this.superchunk$verifyMin = superchunk$descend(top, this.superchunk$verifyHeights);
            this.superchunk$verifyArmed = true;
            return;
        }

        this.heightMapMinimum = Integer.MAX_VALUE;
        for (int j = 0; j < 16; ++j) {
            for (int k = 0; k < 16; ++k) {
                this.precipitationHeightMap[j + (k << 4)] = -999;
            }
        }
        int min = superchunk$descend(top, null);
        if (min != Integer.MAX_VALUE) {
            this.heightMapMinimum = min;
        }

        // Vanilla skylight fill, verbatim (Chunk.generateSkylightMap, second phase).
        if (this.world.provider.hasSkyLight()) {
            final int i = top - 16;
            for (int j = 0; j < 16; ++j) {
                for (int k = 0; k < 16; ++k) {
                    int k1 = 15;
                    int i1 = i + 16 - 1;

                    while (true) {
                        int j1 = this.getBlockLightOpacity(j, i1, k);

                        if (j1 == 0 && k1 != 15) {
                            j1 = 1;
                        }

                        k1 -= j1;

                        if (k1 > 0) {
                            ExtendedBlockStorage extendedblockstorage = this.storageArrays[i1 >> 4];

                            if (extendedblockstorage != null) {
                                extendedblockstorage.setSkyLight(j, i1 & 15, k, k1);
                                this.world.notifyLightSet(new BlockPos((this.x << 4) + j, i1, (this.z << 4) + k));
                            }
                        }

                        --i1;

                        if (i1 <= 0 || k1 <= 0) {
                            break;
                        }
                    }
                }
            }
        }

        this.dirty = true;
        ci.cancel();
    }

    @Inject(method = "generateSkylightMap", at = @At("RETURN"), require = 0)
    private void superchunk$verifyPrime(CallbackInfo ci) {
        if (!SUPERCHUNK$VERIFY || !this.superchunk$verifyArmed) {
            return;
        }
        this.superchunk$verifyArmed = false;
        long n = SUPERCHUNK$CHECKS.incrementAndGet();
        int[] scratch = this.superchunk$verifyHeights;
        for (int idx = 0; idx < 256; ++idx) {
            int expected = scratch[idx];
            // Vanilla only writes on a hit; no-hit columns keep their previous value
            // in both implementations, so only hit columns are comparable.
            if (expected != 0 && this.heightMap[idx] != expected) {
                long bad = SUPERCHUNK$BAD.incrementAndGet();
                if (bad <= 8) {
                    SUPERCHUNK$LOGGER.error(
                            "[primefast] VERIFY MISMATCH chunk ({},{}) column idx={} fast={} vanilla={} (check #{})",
                            this.x, this.z, idx, expected, this.heightMap[idx], n);
                }
            }
        }
        if (this.superchunk$verifyMin != Integer.MAX_VALUE
                && this.heightMapMinimum != this.superchunk$verifyMin) {
            long bad = SUPERCHUNK$BAD.incrementAndGet();
            if (bad <= 8) {
                SUPERCHUNK$LOGGER.error(
                        "[primefast] VERIFY MISMATCH chunk ({},{}) heightMapMinimum fast={} vanilla={} (check #{})",
                        this.x, this.z, this.superchunk$verifyMin, this.heightMapMinimum, n);
            }
        }
        if (n == 1 || n % 64 == 0) {
            SUPERCHUNK$LOGGER.info("[primefast] VERIFY: chunks checked={} MISMATCHES={}",
                    n, SUPERCHUNK$BAD.get());
        }
    }
}
