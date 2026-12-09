package Vystorm.vystorm_core.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The pack's max_format follows the running server, never below the newest client Core has shaders for (26.4 = 104). */
class ServerPackFormatTest {
    @Test
    void givenVersionJsonOf264WhenParsingThenResourceMajorIs104() {
        String json = "{\"id\":\"26.4\",\"pack_version\":{\"resource_major\":104,\"resource_minor\":0,\"data_major\":129,\"data_minor\":0}}";
        assertEquals(104, ServerPackFormat.parse(json));
    }

    @Test
    void givenOldOrBrokenVersionJsonWhenParsingThenOldKeyOrZero() {
        assertEquals(32, ServerPackFormat.parse("{\"pack_version\":{\"resource\":32,\"data\":41}}"));
        assertEquals(0, ServerPackFormat.parse("{\"id\":\"x\"}"));
        assertEquals(0, ServerPackFormat.parse("not json"));
        assertEquals(0, ServerPackFormat.parse("{\"pack_version\":{\"resource_major\":-3}}"));
    }

    @Test
    void givenServerFormatWhenComputingMaxThenHighestOfFloorConfigAndServer() {
        assertEquals(104, PackBuilder.maxFormat(88, 0));
        assertEquals(104, PackBuilder.maxFormat(88, 97));
        assertEquals(110, PackBuilder.maxFormat(88, 110));
        assertEquals(120, PackBuilder.maxFormat(120, 104));
    }

    @Test
    void givenBothOverlaysWhenWritingMcmetaThenRangesDoNotOverlap() {
        String mcmeta = PackBuilder.mcmeta(88, 104, "Vystorm", java.util.Set.of("vystorm_26_3", "vystorm_26_4"));
        assertEquals("{\"pack\":{\"min_format\":88,\"max_format\":104,\"description\":\"Vystorm\"},"
                + "\"overlays\":{\"entries\":[{\"min_format\":97,\"max_format\":103,\"directory\":\"vystorm_26_3\"},"
                + "{\"min_format\":104,\"max_format\":104,\"directory\":\"vystorm_26_4\"}]}}", mcmeta);
    }

    @Test
    void givenANewerServerWhenWritingMcmetaThenThe264OverlayReachesIt() {
        String mcmeta = PackBuilder.mcmeta(88, 110, "Vystorm", java.util.Set.of("vystorm_26_3", "vystorm_26_4"));
        assertTrue(mcmeta.contains("{\"min_format\":104,\"max_format\":110,\"directory\":\"vystorm_26_4\"}"), mcmeta);
        assertTrue(mcmeta.contains("{\"min_format\":97,\"max_format\":103,\"directory\":\"vystorm_26_3\"}"), mcmeta);
    }

    @Test
    void givenNoServerWhenWritingMcmetaThenFloorIs104() {
        assertTrue(PackBuilder.mcmeta(88, "x").contains("\"max_format\":104"));
    }
}
