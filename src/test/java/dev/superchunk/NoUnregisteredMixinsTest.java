package dev.superchunk;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guardrail ensuring every {@code @Mixin}-annotated class under {@code src/main/java}
 * is registered in a {@code mixins.*.json} config, and every registered mixin exists.
 */
class NoUnregisteredMixinsTest {

    private static final Pattern MIXIN_ANNOTATION = Pattern.compile("(?m)^\\s*@Mixin\\b");

    @Test
    void allMixinClassesAreRegisteredAndAllRegisteredMixinsExist() throws IOException {
        Path resourcesDir = Paths.get("src/main/resources");
        Path javaRoot = Paths.get("src/main/java");

        Set<String> registered = new HashSet<String>();
        List<String> missingOnDisk = new ArrayList<String>();

        try (Stream<Path> configs = Files.list(resourcesDir)) {
            for (Path cfg : (Iterable<Path>) configs
                    .filter(p -> p.getFileName().toString().startsWith("mixins.")
                            && p.getFileName().toString().endsWith(".json"))::iterator) {
                String text = new String(Files.readAllBytes(cfg), StandardCharsets.UTF_8);
                JsonObject obj = new JsonParser().parse(text).getAsJsonObject();
                String pkg = obj.get("package").getAsString();
                for (String key : new String[]{"mixins", "client", "server"}) {
                    JsonArray arr = obj.getAsJsonArray(key);
                    if (arr == null) {
                        continue;
                    }
                    for (JsonElement el : arr) {
                        String entry = el.getAsString();
                        String fqcn = pkg + "." + entry;
                        String outer = fqcn.contains("$") ? fqcn.substring(0, fqcn.indexOf('$')) : fqcn;
                        String relPath = outer.replace('.', '/') + ".java";
                        registered.add(relPath);
                        if (!Files.exists(javaRoot.resolve(relPath))) {
                            missingOnDisk.add(cfg.getFileName() + " -> " + relPath);
                        }
                    }
                }
            }
        }

        List<String> unregistered = new ArrayList<String>();
        try (Stream<Path> sources = Files.walk(javaRoot)) {
            for (Path src : (Iterable<Path>) sources.filter(p -> p.toString().endsWith(".java"))::iterator) {
                String rel = javaRoot.relativize(src).toString().replace('\\', '/');
                String content = new String(Files.readAllBytes(src), StandardCharsets.UTF_8);
                if (MIXIN_ANNOTATION.matcher(content).find() && !registered.contains(rel)) {
                    unregistered.add(rel);
                }
            }
        }

        assertTrue(missingOnDisk.isEmpty(), "Registered mixins missing on disk: " + missingOnDisk);
        assertTrue(unregistered.isEmpty(), "Unregistered @Mixin classes in src/main/java: " + unregistered);
    }
}
