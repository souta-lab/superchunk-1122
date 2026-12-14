package dev.superchunk.lithium;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies {@code collections.gamerules.GameRulesMixin} registration and cache invalidation hooks.
 */
class GameRulesMixinWiringTest {

    @Test
    void gameRulesMixinIsRegisteredWithReadAndInvalidationHooks() throws Exception {
        String configJson = new String(
                Files.readAllBytes(Paths.get("src/main/resources/mixins.superchunk.lithium.json")),
                StandardCharsets.UTF_8);
        assertTrue(configJson.contains("\"collections.gamerules.GameRulesMixin\""));

        Path srcPath = Paths.get("src/main/java/dev/superchunk/lithium/mixin/collections/gamerules/GameRulesMixin.java");
        String src = new String(Files.readAllBytes(srcPath), StandardCharsets.UTF_8);
        assertTrue(src.contains("@Mixin(GameRules.class)"));
        assertTrue(src.contains("method = \"addGameRule\""));
        assertTrue(src.contains("method = \"setOrCreateGameRule\""));
        assertTrue(src.contains("method = \"readFromNBT\""));
        assertTrue(src.contains("method = \"getBoolean\""));
        assertTrue(src.contains("method = \"getInt\""));
        assertTrue(src.contains("method = \"getString\""));
        assertTrue(src.contains("method = \"hasRule\""));
    }
}
