package dev.superchunk.worldgen;

import dev.superchunk.scheduler.PopulatePool;
import dev.superchunk.worldgen.threading.asm.ASMTransformerMakeVolatile;
import dev.superchunk.worldgen.threading.asm.MakeVolatile;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

class PopulateSafetyTest {

    @Test
    void makeVolatileMarksAnnotatedAndPackagePrivateFields() {
        ClassNode annotated = new ClassNode();
        annotated.name = "net/minecraft/world/gen/structure/StructureStrongholdPieces$PortalRoom";
        FieldNode hasSpawner = new FieldNode(Opcodes.ACC_PRIVATE, "hasSpawner", "Z", null, null);
        hasSpawner.visibleAnnotations = Collections.singletonList(
                new AnnotationNode(Type.getDescriptor(MakeVolatile.class)));
        annotated.fields.add(hasSpawner);

        ASMTransformerMakeVolatile.transform(annotated);
        assertTrue((hasSpawner.access & Opcodes.ACC_VOLATILE) != 0);

        ClassNode stairs2 = new ClassNode();
        stairs2.name = "net/minecraft/world/gen/structure/StructureStrongholdPieces$Stairs2";
        FieldNode lastPlacedSrg = new FieldNode(
                Opcodes.ACC_PUBLIC, "field_75027_a",
                "Lnet/minecraft/world/gen/structure/StructureStrongholdPieces$PieceWeight;", null, null);
        stairs2.fields.add(lastPlacedSrg);
        ASMTransformerMakeVolatile.transform(stairs2);
        assertTrue((lastPlacedSrg.access & Opcodes.ACC_VOLATILE) != 0);

        ClassNode monument = new ClassNode();
        monument.name = "net/minecraft/world/gen/structure/StructureOceanMonumentPieces$MonumentBuilding";
        FieldNode srcSrg = new FieldNode(
                Opcodes.ACC_PRIVATE, "field_175845_o",
                "Lnet/minecraft/world/gen/structure/StructureOceanMonumentPieces$RoomDefinition;", null, null);
        FieldNode coreSrg = new FieldNode(
                Opcodes.ACC_PRIVATE, "field_175844_p",
                "Lnet/minecraft/world/gen/structure/StructureOceanMonumentPieces$RoomDefinition;", null, null);
        monument.fields.add(srcSrg);
        monument.fields.add(coreSrg);
        ASMTransformerMakeVolatile.transform(monument);
        assertTrue((srcSrg.access & Opcodes.ACC_VOLATILE) != 0);
        assertTrue((coreSrg.access & Opcodes.ACC_VOLATILE) != 0);
    }

    @Test
    void decorationBiomesRestoreUnwindsLeakedFrames() {
        DecorationBiomes.Frame before = DecorationBiomes.current();
        try {
            DecorationBiomes.Frame outer = DecorationBiomes.begin(1, 2);
            DecorationBiomes.Frame saved = DecorationBiomes.current();
            assertSame(outer, saved);
            // Simulate exception inside nested populate that never calls end()
            DecorationBiomes.begin(3, 4);
            DecorationBiomes.begin(5, 6);
            DecorationBiomes.restore(saved);
            assertSame(outer, DecorationBiomes.current());
            DecorationBiomes.end();
            assertSame(before, DecorationBiomes.current());
        } finally {
            DecorationBiomes.restore(before);
        }
    }

    @Test
    void populatePoolRegistryClosesOnUnloadAndShutdown() {
        Object ownerA = new Object();
        Object ownerB = new Object();
        PopulatePool poolA = PopulatePool.getOrCreate(ownerA, 1);
        PopulatePool poolB = PopulatePool.getOrCreate(ownerB, 1);
        assertSame(poolA, PopulatePool.getIfPresent(ownerA));
        assertFalse(poolA.isClosed());

        PopulatePool.closeFor(ownerA);
        assertTrue(poolA.isClosed());
        assertNull(PopulatePool.getIfPresent(ownerA));
        assertFalse(poolB.isClosed());

        PopulatePool.closeAll();
        assertTrue(poolB.isClosed());
        assertNull(PopulatePool.getIfPresent(ownerB));
    }
}
