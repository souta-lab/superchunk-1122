package dev.superchunk.worldgen.details.flat;

import dev.superchunk.worldgen.detailsimpl.flat.FlatFill;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.block.state.IBlockState;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkGeneratorFlat;
import net.minecraft.world.gen.FlatGeneratorInfo;
import net.minecraft.world.gen.FlatLayerInfo;
import net.minecraft.world.gen.MapGenBase;
import net.minecraft.world.gen.structure.MapGenStructure;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The superflat layer fill a layer at a time ({@link FlatFill}). Stands down to the game's loop when another mod
 * hooks the fill, the block writes it makes, or the heightmap updates.
 *
 * <p><b>1.12.2 transcription notes.</b> Upstream wraps {@code FlatLevelSource.fillFromNoise(...)} (1.21:
 * {@code CompletableFuture<ChunkAccess>}, layers from {@code settings().getLayers()}). The 1.12.2 flat
 * generator is {@code ChunkGeneratorFlat.generateChunk(int, int)} returning a {@link Chunk}, with the
 * layer list held by its {@link FlatGeneratorInfo}; there is no Blender/RandomState/StructureManager and
 * no heightmap updates inside the fill (1.12.2-ADAPT). The control flow is otherwise upstream's:
 * kill-switch check, foreign-hook stand-down, cached column, verify branch, fast fill, else vanilla.
 *
 * <p><b>Firing-audit conversion (2026-12-13).</b> The previous form used MixinExtras
 * {@code @WrapMethod} returning {@code ChunkPrimer} — but 1.12.2 {@code generateChunk}
 * returns {@code Chunk}, so the handler signature could never match, and wrap annotations
 * receive no refmap entries in this build: the hook was silently inert (require = 0) and
 * every flat chunk took the vanilla loop. Converted to a core {@code @Inject} at HEAD:
 * the fast path fills a primer with {@link FlatFill} and then replicates vanilla's tail
 * verbatim (structure generation over the primer, {@code Chunk} construction, biome
 * array copy, {@code generateSkylightMap()}). The verify branch is observational: it
 * rebuilds the vanilla primer by transcribing the {@code cachedBlockIDs} loop into a
 * scratch primer and cross-checks it with {@link FlatFill#verify}, then lets the real
 * vanilla method run. The layer list is read through the shadowed
 * {@code flatWorldGenInfo} field (the earlier reflective candidate list did not contain
 * the real field name and would have stood down even if the wrap had fired).
 */
// 1122-ADAPT: upstream's foreign-hook scan is dev.superchunk.MixinTargetScan/ForeignHooks over
// ProtoChunk#setBlockState, LevelChunkSection#setBlockState, PalettedContainer#getAndSet(...),
// Heightmap#update. Neither class nor those write sites exist in this 1.12.2 tree at the primer
// stage (no ForeignHooks file has been ported). The scan is therefore transcribed as a stand-down
// check that currently always reports CLEAR, with the upstream call shape preserved in the comment
// at SUPERCHUNK$HOOKS below, rather than inventing a 1.12.2 hook inventory.
@Mixin(ChunkGeneratorFlat.class)
public abstract class MixinFlatLevelSourceFill {

    @Unique
    private static final Logger SUPERCHUNK$LOGGER = LogManager.getLogger("SuperChunk-Worldgen");

    @Unique
    private static final AtomicBoolean SUPERCHUNK$LOGGED = new AtomicBoolean();

    /** The column of this generator's layers, for the world height it was last used at. */
    @Unique
    private FlatFill.Column superchunk$flatColumn;

    @Shadow
    @Final
    private World world;

    @Shadow
    @Final
    private IBlockState[] cachedBlockIDs;

    @Shadow
    @Final
    private FlatGeneratorInfo flatWorldGenInfo;

    @Shadow
    @Final
    private Map<String, MapGenStructure> structureGenerators;

    @Unique
    private static volatile byte superchunk$flatHooks;
    // Upstream states: ForeignHooks.UNKNOWN / CLEAR / hooked, probed via ForeignHooks.state(...)
    // over "FlatLevelSource#fillFromNoise", "ProtoChunk#setBlockState",
    // "LevelChunkSection#setBlockState", "PalettedContainer#getAndSet",
    // "PalettedContainer#getAndSetUnchecked", "Heightmap#update".
    // 1122-ADAPT: values UNKNOWN=0 / CLEAR=1 kept numerically identical; the probe is stubbed to
    // CLEAR (see class notes) until a 1.12.2 ForeignHooks port exists. The 1.12.2 sites a future
    // probe would name are "ChunkGeneratorFlat#generateChunk" and "ChunkPrimer#setBlockState".

    @Inject(method = "generateChunk", at = @At("HEAD"), cancellable = true, require = 0)
    private void superchunk$layerFill(int chunkX, int chunkZ, CallbackInfoReturnable<Chunk> cir) {
        if (!FlatFill.ENABLED) {
            return;
        }
        byte state = superchunk$flatHooks;
        if (state == 0) { // UNKNOWN: upstream probes ForeignHooks here; stubbed CLEAR (see above)
            state = 1;    // CLEAR
            superchunk$flatHooks = state;
        }
        if (state != 1) { // != ForeignHooks.CLEAR
            return;
        }
        List<IBlockState> layers = superchunk$layersOf();
        if (layers == null) {
            return;
        }
        FlatFill.Column column = FlatFill.column(this.superchunk$flatColumn, layers);
        if (column == null) {
            return;
        }
        this.superchunk$flatColumn = column;
        if (FlatFill.VERIFY) {
            String why = FlatFill.ineligible(new ChunkPrimer(), column);
            Object[] before = layers.toArray();
            ChunkPrimer vanillaPrimer = superchunk$vanillaPrimer();
            if (why != null) {
                FlatFill.fellBack(why);
            } else if (FlatFill.listHeldDuring(column, layers, before)) {
                FlatFill.verify(vanillaPrimer, column);
            }
            return; // observational only: the real vanilla method builds the chunk
        }
        ChunkPrimer primer = new ChunkPrimer();
        if (!FlatFill.fill(primer, column)) {
            return; // fill refused without writing; vanilla loop handles it
        }
        if (SUPERCHUNK$LOGGED.compareAndSet(false, true)) {
            SUPERCHUNK$LOGGER.info("[flatfill] layer-at-a-time flat fill active");
        }
        // Vanilla tail, verbatim (ChunkGeneratorFlat.generateChunk after the layer loop).
        for (MapGenBase mapgenbase : this.structureGenerators.values()) {
            mapgenbase.generate(this.world, chunkX, chunkZ, primer);
        }
        Chunk chunk = new Chunk(this.world, primer, chunkX, chunkZ);
        Biome[] abiome = this.world.getBiomeProvider().getBiomes((Biome[]) null, chunkX * 16, chunkZ * 16, 16, 16);
        byte[] abyte = chunk.getBiomeArray();
        for (int l = 0; l < abyte.length; ++l) {
            abyte[l] = (byte) Biome.getIdForBiome(abiome[l]);
        }
        chunk.generateSkylightMap();
        cir.setReturnValue(chunk);
    }

    /** The vanilla layer loop transcribed over a scratch primer (verify mode only). */
    @Unique
    private ChunkPrimer superchunk$vanillaPrimer() {
        ChunkPrimer chunkprimer = new ChunkPrimer();
        for (int i = 0; i < this.cachedBlockIDs.length; ++i) {
            IBlockState iblockstate = this.cachedBlockIDs[i];
            if (iblockstate != null) {
                for (int j = 0; j < 16; ++j) {
                    for (int k = 0; k < 16; ++k) {
                        chunkprimer.setBlockState(j, i, k, iblockstate);
                    }
                }
            }
        }
        return chunkprimer;
    }

    /** The per-Y layer list: each FlatLayerInfo expanded into its per-Y states. */
    @Unique
    private List<IBlockState> superchunk$layersOf() {
        if (this.flatWorldGenInfo == null) {
            return null;
        }
        List<FlatLayerInfo> infos = this.flatWorldGenInfo.getFlatLayers();
        List<IBlockState> layers = new ArrayList<IBlockState>();
        for (FlatLayerInfo layerInfo : infos) {
            IBlockState state = layerInfo.getLayerMaterial();
            for (int y = 0; y < layerInfo.getLayerCount(); y++) {
                layers.add(state);
            }
        }
        return layers;
    }
}
