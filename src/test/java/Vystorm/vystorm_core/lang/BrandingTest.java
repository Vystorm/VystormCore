package Vystorm.vystorm_core.lang;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** T-784 (0.88.2): {@code branding.name} replaces "Vystorm" in prefixes and headings players see. */
class BrandingTest {
    private static final String YAML = """
            heading: "<gold>{brand}</gold> » {tab}"
            prefix: "<gold>[Vystorm] <gray>Hello"
            plain-name: "Vystorm Core needs Vystorm plugins"
            lines:
              - "[Vystorm] one"
              - "{brand} two"
            """;

    @AfterEach void reset() { Localization.get().setBrand(null); }

    private static String plain(Lang lang, String key, Object... placeholders) {
        return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(lang.component("en", key, placeholders));
    }

    @Test void givenDefault_thenTextsUnchangedAndTokenShowsVystorm() {
        Localization.get().setBrand("");
        Lang lang = Lang.create("brandtest", Map.of("en", YAML));
        assertEquals("Vystorm » Tools", plain(lang, "heading", "tab", "Tools"));
        assertEquals("[Vystorm] Hello", plain(lang, "prefix"));
        assertEquals("Vystorm Core needs Vystorm plugins", plain(lang, "plain-name"));
    }

    @Test void givenOwnName_thenPrefixAndHeadingUseItButProductNamesStay() {
        Localization.get().setBrand("MeinServer");
        Lang lang = Lang.create("brandtest", Map.of("en", YAML));
        assertEquals("MeinServer » Tools", plain(lang, "heading", "tab", "Tools"));
        assertEquals("[MeinServer] Hello", plain(lang, "prefix"));
        assertEquals("Vystorm Core needs Vystorm plugins", plain(lang, "plain-name"), "admin/product texts keep the name");
        assertEquals("[MeinServer] one\nMeinServer two", lang.raw("en", "lines"));
        assertEquals("<red>[MeinServer Farms] <gray>No", Localization.branded("<red>[VystormFarms] <gray>No", "MeinServer"));
        assertEquals("[VystormFarms] x", Localization.branded("[VystormFarms] x", "Vystorm"));
        assertEquals(2, lang.lines("en", "lines").size());
        // the jar text stays a template for editors
        assertEquals("<gold>{brand}</gold> » {tab}", lang.translation("en", "heading").orElseThrow());
    }

    @Test void givenNameWithTagsOrCodes_thenShownAsWritten() {
        Localization.get().setBrand("&6<red>Ice{x}Land");
        assertEquals("<red>Ice{x}Land", Localization.get().brand());
        Lang lang = Lang.create("brandtest", Map.of("en", YAML));
        assertEquals("<red>Ice(x)Land » T", plain(lang, "heading", "tab", "T"));
        Localization.get().setBrand("x".repeat(40));
        assertEquals(32, Localization.get().brand().length());
        Localization.get().setBrand("   ");
        assertEquals("Vystorm", Localization.get().brand());
    }

    @Test void givenCoreConfig_thenBrandingNameIsRead() {
        YamlConfiguration config = new YamlConfiguration();
        config.set("branding.name", "Craftia");
        Localization.get().configure(config);
        assertEquals("Craftia", Localization.get().brand());
        Localization.get().configure(new YamlConfiguration());
        assertEquals("Vystorm", Localization.get().brand(), "a missing key means the default");
    }

    @Test void givenRegisteredBundle_whenNameChanges_thenCachedTextFollows() {
        Lang core = Localization.get().core();
        Localization.get().setBrand(null);
        String before = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(core.component("en", "hub.title"));
        assertTrue(before.contains("Vystorm"), before);
        Localization.get().setBrand("Craftia");
        String after = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(core.component("en", "hub.title"));
        assertEquals(before.replace("Vystorm", "Craftia"), after);
    }

    @Test void givenAllCoreBundles_thenEveryBrandTokenIsInTheSameKeysAsInEnglish() {
        Lang core = Localization.get().core();
        Localization.get().setBrand("Craftia");
        for (String key : List.of("hub.heading", "hub.title", "menu.directory.title", "review.one", "updates.join", "pack.prompt")) {
            for (String code : List.of("en", "de", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el")) {
                String text = core.raw(code, key);
                assertTrue(text.contains("Craftia"), code + " " + key + ": " + text);
                assertFalse(text.contains("{brand}"), code + " " + key);
            }
        }
    }
}
