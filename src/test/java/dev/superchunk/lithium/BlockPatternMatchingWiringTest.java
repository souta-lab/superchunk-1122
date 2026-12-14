package dev.superchunk.lithium;

import dev.superchunk.SuperChunkMixinPlugin;
import dev.superchunk.lithium.common.world.block_pattern_matching.BlockSearch;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Wiring and behavior tests for q-superchunk-port-0289 (§4.2-7 block_pattern_matching).
 */
class BlockPatternMatchingWiringTest {

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @Test
    void blockPatternMixinRegisteredAndStandsDownWithLoliASM() throws Exception {
        InputStream in = BlockPatternMatchingWiringTest.class.getResourceAsStream("/mixins.superchunk.lithium.json");
        assertNotNull(in, "mixins.superchunk.lithium.json must be on test classpath");
        String json;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            json = reader.lines().collect(Collectors.joining("\n"));
        }
        assertTrue(json.contains("\"block_pattern_matching.BlockPatternMixin\""),
                "BlockPatternMixin must be registered in mixins.superchunk.lithium.json");
        assertTrue(json.contains("\"block_pattern_matching.EndDragonFightMixin\""),
                "EndDragonFightMixin must remain registered in mixins.superchunk.lithium.json");

        SuperChunkMixinPlugin plugin = new SuperChunkMixinPlugin();
        Field hasLoliASM = SuperChunkMixinPlugin.class.getDeclaredField("hasLoliASM");
        hasLoliASM.setAccessible(true);
        hasLoliASM.setBoolean(plugin, true);

        assertTrue(plugin.shouldApplyMixin("net.minecraft.block.state.pattern.BlockPattern",
                "dev.superchunk.lithium.mixin.block_pattern_matching.BlockPatternMixin"),
                "BlockPatternMixin has no LoliASM overlap and must stay enabled under per-feature stand-down");
    }

    @Test
    void blockSearchCountsAndShortCircuitsAtFindMax() {
        ExtendedBlockStorage section = new ExtendedBlockStorage(0, true);
        int placed = 0;
        for (int y = 0; y < 4 && placed < 41; y++) {
            for (int z = 0; z < 4 && placed < 41; z++) {
                for (int x = 0; x < 4 && placed < 41; x++) {
                    section.set(x, y, z, Blocks.BEDROCK.getDefaultState());
                    placed++;
                }
            }
        }
        assertEquals(41, placed);

        // Full box has 41 bedrock; findMax=41 stops at 41, findMax=10 stops early at 10.
        assertEquals(41, BlockSearch.countBlocksInBoxInSection(section, 0, 0, 0, 3, 3, 3, Blocks.BEDROCK, 41));
        assertEquals(10, BlockSearch.countBlocksInBoxInSection(section, 0, 0, 0, 3, 3, 3, Blocks.BEDROCK, 10));
        // Smaller sub-box (x=0..1, y=0..1, z=0..1) has 8 bedrock.
        assertEquals(8, BlockSearch.countBlocksInBoxInSection(section, 0, 0, 0, 1, 1, 1, Blocks.BEDROCK, 41));
        // Unrelated block returns 0.
        assertEquals(0, BlockSearch.countBlocksInBoxInSection(section, 0, 0, 0, 3, 3, 3, Blocks.OBSIDIAN, 1));
    }
}
