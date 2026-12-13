package dev.superchunk.worldgen.detailsimpl.heightmap;

/**
 * The heightmap cache contract, transcribed from upstream's {@code OreRuns.TopHolder}.
 *
 * <p>1122-ADAPT (q-0260): upstream nests this interface inside {@code MixinHeightmapTop} and
 * has the mixin {@code implements MixinHeightmapTop.TopHolder}. javac 8 rejects that shape
 * ("cyclic inheritance involving MixinHeightmapTop", and the simple name is not in scope in
 * the implements clause), so the interface lives as a top-level type in the same package and
 * the mixin implements it directly. The method contract is unchanged.
 */
public interface TopHolder {

    MixinHeightmapTop.Top superchunk$top();

    void superchunk$setTop(MixinHeightmapTop.Top top);
}
