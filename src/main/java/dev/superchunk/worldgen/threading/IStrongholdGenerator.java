/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/common/IStrongholdGenerator.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.worldgen.threading;

import net.minecraft.world.gen.structure.StructureStrongholdPieces;

/**
 * Duck implanted on {@link StructureStrongholdPieces} by MixinStrongholdGenerator: exposes
 * the thread-local replacement of the vanilla static {@code strongComponentType} (1.21 mojmap
 * {@code imposedPiece}) so the Stairs buildComponent redirect
 * (MixinStrongholdGeneratorSpiralStaircase) writes the SAME per-thread slot the piece picker
 * reads.
 */
public interface IStrongholdGenerator {

    ThreadLocal<Class<? extends StructureStrongholdPieces.Stronghold>> superchunk$getActivePieceTypeThreadLocal();

    class Holder {
        @SuppressWarnings({"InstantiationOfUtilityClass", "ConstantConditions"})
        public static final IStrongholdGenerator INSTANCE = (IStrongholdGenerator) new StructureStrongholdPieces();
    }

}
