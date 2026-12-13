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

import java.util.Collection;
import java.util.stream.Stream;

/**
 * NOTE (q-0243): this transformer only takes effect once SuperChunkMixinPlugin.preApply
 * calls it for the threading mixins (the plugin file is outside this wave's scope).
 */
public class ASMTransformerMakeVolatile {

    static final Logger LOGGER = LogManager.getLogger("SuperChunk (threading_issues) ASM Transformer");

    public static void transform(ClassNode classNode) {
        classNode.fields.stream()
                .filter(fieldNode ->
                        Stream.concat(Stream.ofNullable(fieldNode.visibleAnnotations), Stream.ofNullable(fieldNode.invisibleAnnotations))
                                .flatMap(Collection::stream)
                                .anyMatch(annotationNode -> Type.getDescriptor(MakeVolatile.class).equals(annotationNode.desc))
                )
                .forEach(fieldNode -> {
                    LOGGER.debug("Making field L{};{}:{} volatile", classNode.name, fieldNode.name, fieldNode.desc);
                    fieldNode.access |= Opcodes.ACC_VOLATILE;
                });
    }

}
