package dev.superchunk.lithium.forge1122;

import dev.superchunk.lithium.upstream.common.services.PlatformMappingInformation;
import net.minecraft.launchwrapper.Launch;

import java.lang.reflect.Method;

/**
 * 1.12.2 / Cleanroom implementation of {@link PlatformMappingInformation}
 * (registered in {@code META-INF/services}, q-superchunk-port peripheral wiring).
 *
 * <p>Upstream's NeoForge implementation simply returns the mojmap name because
 * the NeoForge runtime is mojmap-named. The 1.12.2 runtime is MCP-named in a
 * deobfuscated (development) environment and SRG-named in production, so the
 * caller's two candidate names are resolved against the actual runtime class:
 * whichever name the owner class really declares is the runtime name. The
 * call convention for this port is the upstream one: {@code method} is the
 * name in the {@code fromMappings} namespace (callers here pass the SRG name,
 * e.g. {@code func_180634_a}) and {@code mojmap} is the readable MCP name
 * (e.g. {@code onEntityCollision}).
 */
public class ForgeMappingInformation implements PlatformMappingInformation {

    @Override
    public String mapMethodName(String fromMappings, String clazz, String method, String argsDescriptor, String mojmap) {
        if (method == null || method.equals(mojmap)) {
            return mojmap;
        }
        try {
            Class<?> owner = Class.forName(clazz.replace('/', '.'), false,
                    ForgeMappingInformation.class.getClassLoader());
            boolean hasReadable = false;
            boolean hasMapped = false;
            for (Method declared : owner.getDeclaredMethods()) {
                if (declared.getName().equals(mojmap)) {
                    hasReadable = true;
                } else if (declared.getName().equals(method)) {
                    hasMapped = true;
                }
            }
            if (hasReadable) {
                return mojmap;
            }
            if (hasMapped) {
                return method;
            }
        } catch (Throwable ignored) {
            // Fall through to the environment flag below.
        }
        Object deobfuscated = Launch.blackboard == null ? null : Launch.blackboard.get("fml.deobfuscatedEnvironment");
        return Boolean.TRUE.equals(deobfuscated) ? mojmap : method;
    }
}
