/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/asm/ASMTransformerMakeVolatile.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.worldgen.threading.asm;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Marks target class fields carrying {@link MakeVolatile} (or listed in
 * {@link #PACKAGE_PRIVATE_VOLATILE_FIELDS} for package-private field types that
 * cannot be named in a cross-package {@code @Shadow}) as {@code volatile}.
 *
 * <p>Must be invoked from {@code SuperChunkMixinPlugin.postApply}, after Mixin
 * has merged {@code @Shadow} field annotations onto the target {@link ClassNode}.
 */
public class ASMTransformerMakeVolatile {

    static final Logger LOGGER = LogManager.getLogger("SuperChunk (threading_issues) ASM Transformer");

    // Package-private field types (PieceWeight / RoomDefinition) cannot be
    // named in @Shadow declarations from dev.superchunk.mixin.worldgen.threading
    // without causing a descriptor mismatch against vanilla/SRG. Match them
    // directly by target class + MCP/SRG field name in postApply instead.
    private static final Map<String, Set<String>> PACKAGE_PRIVATE_VOLATILE_FIELDS;

    static {
        Map<String, Set<String>> m = new HashMap<>();
        m.put("net/minecraft/world/gen/structure/StructureNetherBridgePieces$Start",
                Collections.unmodifiableSet(new HashSet<>(Arrays.asList("lastPlaced", "field_74970_a"))));
        m.put("net/minecraft/world/gen/structure/StructureOceanMonumentPieces$MonumentBuilding",
                Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
                        "sourceRoom", "field_175845_o", "coreRoom", "field_175844_p"))));
        m.put("net/minecraft/world/gen/structure/StructureStrongholdPieces$Stairs2",
                Collections.unmodifiableSet(new HashSet<>(Arrays.asList("lastPlaced", "field_75027_a"))));
        PACKAGE_PRIVATE_VOLATILE_FIELDS = Collections.unmodifiableMap(m);
    }

    public static void transform(ClassNode classNode) {
        final String makeVolatileDesc = Type.getDescriptor(MakeVolatile.class);
        final Set<String> namedFields = PACKAGE_PRIVATE_VOLATILE_FIELDS.get(classNode.name);
        classNode.fields.stream()
                .filter(fieldNode -> {
                    if (namedFields != null && namedFields.contains(fieldNode.name)) {
                        return true;
                    }
                    return Stream.concat(
                                    Stream.ofNullable(fieldNode.visibleAnnotations),
                                    Stream.ofNullable(fieldNode.invisibleAnnotations))
                            .flatMap(Collection::stream)
                            .anyMatch(annotationNode -> makeVolatileDesc.equals(annotationNode.desc));
                })
                .forEach(fieldNode -> {
                    if ((fieldNode.access & Opcodes.ACC_VOLATILE) == 0) {
                        fieldNode.access |= Opcodes.ACC_VOLATILE;
                        LOGGER.info("Making field L{};{}:{} volatile", classNode.name, fieldNode.name, fieldNode.desc);
                    }
                });
    }

}
