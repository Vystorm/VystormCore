package Vystorm.vystorm_core.screen.internal;

import static org.junit.jupiter.api.Assertions.*;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

class ScreenSpritesTest {
    @Test void givenShippedList_thenBuildingMaterialsUseTheirBaseTextures() {
        assertEquals("block/oak_planks", ScreenSprites.of("OAK_BUTTON").sprite());
        assertEquals("block/bamboo_planks", ScreenSprites.of("BAMBOO_BUTTON").sprite());
        assertEquals("block/nether_bricks", ScreenSprites.of("NETHER_BRICK_SLAB").sprite());
        assertEquals("block/cobblestone", ScreenSprites.of("COBBLESTONE_SLAB").sprite());
        assertEquals("block/oak_log", ScreenSprites.of("OAK_WOOD").sprite());
        assertEquals("block/crimson_stem", ScreenSprites.of("CRIMSON_HYPHAE").sprite());
        assertEquals("block/copper_block", ScreenSprites.of("WAXED_COPPER_BLOCK").sprite());
        assertEquals("block/red_wool", ScreenSprites.of("RED_CARPET").sprite());
        assertEquals("block/red_bed_head_up", ScreenSprites.of("RED_BED").sprite());
        assertEquals("item/chest_minecart", ScreenSprites.of("CHEST").sprite());
        assertEquals("item/diamond", ScreenSprites.of("DIAMOND").sprite());
        assertEquals("block/oak_planks", ScreenSprites.of("OAK_PLANKS").sprite());
        assertSame(ScreenSprites.of("OAK_BUTTON"), ScreenSprites.of("OAK_BUTTON"));
    }

    @Test void givenDirectAndDerivedCandidates_thenDirectWins() {
        assertEquals("item/oak_button", ScreenSprites.of("OAK_BUTTON", Set.of("item/oak_button", "block/oak_planks")).sprite());
        assertEquals("block/red_wool", ScreenSprites.of("RED_BED", Set.of("block/red_wool")).sprite());
    }

    @Test void givenShippedList_thenVariantsUseTheirStageColorOrFrame() {
        assertEquals("block/weathered_copper", ScreenSprites.of("WAXED_WEATHERED_COPPER_GOLEM_STATUE").sprite());
        assertEquals("block/exposed_copper", ScreenSprites.of("EXPOSED_COPPER_CHEST").sprite());
        assertEquals("block/stone_bricks", ScreenSprites.of("INFESTED_STONE_BRICKS").sprite());
        assertEquals("block/oak_planks", ScreenSprites.of("PETRIFIED_OAK_SLAB").sprite());
        assertEquals("block/blue_wool", ScreenSprites.of("BLUE_BANNER").sprite());
        assertEquals("block/suspicious_gravel_0", ScreenSprites.of("SUSPICIOUS_GRAVEL").sprite());
        assertEquals("block/suspicious_sand_0", ScreenSprites.of("SUSPICIOUS_SAND").sprite());
        assertEquals("block/quartz_block_bottom", ScreenSprites.of("SMOOTH_QUARTZ_SLAB").sprite());
    }

    @Test void givenFormerPaperIcons_thenOnlyKnownExceptionsMayUsePaper() throws IOException {
        try (var input = ScreenSpritesTest.class.getResourceAsStream("/fallback_before.txt")) {
            assertNotNull(input);
            var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
            List<String> materials = reader.lines().distinct().toList();
            assertEquals(379, materials.size());
            List<String> remaining = materials.stream()
                    .filter(name -> ScreenSprites.FALLBACK.equals(ScreenSprites.of(name))).toList();
            assertTrue(Set.of("DECORATED_POT", "SHIELD", "PLAYER_HEAD").containsAll(remaining),
                    () -> remaining.size() + " paper icons: " + remaining);
        }
    }

    @Test void givenShippedList_thenItemsBlocksAndAnimatedItemsResolve() {
        assertEquals(new ScreenSprites.Sprite("minecraft:items", "item/writable_book"), ScreenSprites.of("WRITABLE_BOOK"));
        assertEquals(new ScreenSprites.Sprite("minecraft:items", "item/compass_00"), ScreenSprites.of("COMPASS"));
        assertEquals(new ScreenSprites.Sprite("minecraft:blocks", "block/stone"), ScreenSprites.of("STONE"));
        assertEquals("minecraft:blocks", ScreenSprites.of("GRASS_BLOCK").atlas());
        assertTrue(ScreenSprites.of("GRASS_BLOCK").sprite().startsWith("block/grass_block"));
    }

    @Test void givenUnknownMaterial_thenPaper() {
        assertEquals(ScreenSprites.FALLBACK, ScreenSprites.of("NOT_A_THING"));
        assertEquals(ScreenSprites.FALLBACK, ScreenSprites.of(null));
    }
}
