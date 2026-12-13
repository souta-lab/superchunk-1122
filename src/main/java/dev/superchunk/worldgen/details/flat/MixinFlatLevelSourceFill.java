package dev.superchunk.worldgen.details.flat;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.lang.reflect.Field;
import java.util.List;
import net.minecraft.block.state.IBlockState;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkProviderFlat;
import net.minecraft.world.gen.FlatGeneratorInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * The superflat layer fill a layer at a time ({@link FlatFill}). Stands down to the game's loop when another mod
 * hooks the fill, the block writes it makes, or the heightmap updates.
 *
 * <p><b>1.12.2 transcription notes.</b> Upstream wraps {@code FlatLevelSource.fillFromNoise(...)} (1.21:
 * {@code CompletableFuture<ChunkAccess>}, layers from {@code settings().getLayers()}). The 1.12.2 flat
 * generator is {@code ChunkProviderFlat.generateChunk(int, int)} returning a {@link ChunkPrimer}, with the
 * layer list held by its {@link FlatGeneratorInfo}; there is no Blender/RandomState/StructureManager and
 * no heightmap updates inside the fill (1.12.2-ADAPT). The control flow is otherwise upstream's verbatim:
 * kill-switch check, foreign-hook stand-down, cached column, verify branch, fast fill, else original.
 * This class is <b>not</b> registered as a mixin in this batch (ordinary class in the details/flat
 * package, per the task); {@code @Mixin}/{@code @WrapMethod} are kept with the 1.12.2 target/method
 * names so registering it later is a one-line config change.
 */
// 1122-ADAPT: upstream's foreign-hook scan is dev.superchunk.MixinTargetScan/ForeignHooks over
// ProtoChunk#setBlockState, LevelChunkSection#setBlockState, PalettedContainer#getAndSet(...),
// Heightmap#update. Neither class nor those write sites exist in this 1.12.2 tree at the primer
// stage (no ForeignHooks file has been ported). The scan is therefore transcribed as a stand-down
// check that currently always reports CLEAR, with the upstream call shape preserved in the comment
// at SUPERCHUNK$HOOKS below, rather than inventing a 1.12.2 hook inventory.
@Mixin(ChunkProviderFlat.class)
public abstract class MixinFlatLevelSourceFill {

    /** The column of this generator's layers, for the world height it was last used at. */
    @Unique
    private FlatFill.Column superchunk$flatColumn;

    @Unique
    private static volatile byte superchunk$flatHooks;
    // Upstream states: ForeignHooks.UNKNOWN / CLEAR / hooked, probed via ForeignHooks.state(...)
    // over "FlatLevelSource#fillFromNoise", "ProtoChunk#setBlockState",
    // "LevelChunkSection#setBlockState", "PalettedContainer#getAndSet",
    // "PalettedContainer#getAndSetUnchecked", "Heightmap#update".
    // 1122-ADAPT: values UNKNOWN=0 / CLEAR=1 kept numerically identical; the probe is stubbed to
    // CLEAR (see class notes) until a 1.12.2 ForeignHooks port exists. The 1.12.2 sites a future
    // probe would name are "ChunkProviderFlat#generateChunk" and "ChunkPrimer#setBlockState".

    @WrapMethod(method = "generateChunk", require = 0)
    private ChunkPrimer superchunk$layerFill(int chunkX, int chunkZ, Operation<ChunkPrimer> original) {
        if (!FlatFill.ENABLED) {
            return original.call(chunkX, chunkZ);
        }
        byte state = superchunk$flatHooks;
        if (state == 0) { // UNKNOWN: upstream probes ForeignHooks here; stubbed CLEAR (see above)
            state = 1;    // CLEAR
            superchunk$flatHooks = state;
        }
        if (state != 1) { // != ForeignHooks.CLEAR
            return original.call(chunkX, chunkZ);
        }
        // 1122-ADAPT: ((FlatLevelSource)(Object)this).settings().getLayers()
        // -> the FlatGeneratorInfo of this ChunkProviderFlat, read reflectively because its MCP
        // field name is not part of this batch's verified surface (tried in order below).
        List<IBlockState> layers = superchunk$layersOf((ChunkProviderFlat) (Object) this);
        if (layers == null) {
            return original.call(chunkX, chunkZ);
        }
        FlatFill.Column column = FlatFill.column(this.superchunk$flatColumn, layers);
        if (column == null) {
            return original.call(chunkX, chunkZ);
        }
        this.superchunk$flatColumn = column;
        if (FlatFill.VERIFY) {
            String why = FlatFill.ineligible(new ChunkPrimer(), column);
            Object[] before = layers.toArray();
            ChunkPrimer result = original.call(chunkX, chunkZ);
            if (why != null) {
                FlatFill.fellBack(why);
            } else if (FlatFill.listHeldDuring(column, layers, before)) {
                FlatFill.verify(result, column);
            }
            return result;
        }
        // 1122-ADAPT: upstream fills the ChunkAccess in place. 1.12.2 generateChunk creates the
        // primer inside the original method, so the fast path must create a primer itself, fill it,
        // and return it; when FlatFill.fill refuses, the original (game loop) primer is used and the
        // half-filled one discarded (fill() writes nothing when it returns false).
        ChunkPrimer primer = new ChunkPrimer();
        if (FlatFill.fill(primer, column)) {
            return primer;
        }
        return original.call(chunkX, chunkZ);
    }

    // 1122-ADAPT: reflective FlatGeneratorInfo lookup (field name candidates; SRG name first is
    // deliberately NOT assumed -- this batch did not verify the field's SRG name, hence the
    // try-each-name approach and the null -> original-loop stand-down above).
    @Unique
    private static List<IBlockState> superchunk$layersOf(ChunkProviderFlat generator) {
        String[] names = {"flatGeneratorSettings", "generatorSettings", "settings", "info", "field_185079_c"};
        for (int i = 0; i < names.length; i++) {
            try {
                Field f = findField(ChunkProviderFlat.class, names[i]);
                if (f == null) {
                    continue;
                }
                Object info = f.get(generator);
                if (info instanceof FlatGeneratorInfo) {
                    return ((FlatGeneratorInfo) info).getFlatLayers();
                }
            } catch (IllegalAccessException e) {
                // fall through to the next candidate / stand-down
            }
        }
        return null;
    }

    @Unique
    private static Field findField(Class<?> owner, String name) {
        Class<?> c = owner;
        while (c != null) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException e) {
                c = c.getSuperclass();
            }
        }
        return null;
    }
}
