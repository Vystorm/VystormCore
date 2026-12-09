package Vystorm.vystorm_core._uiMethods.settings;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 0.84.0: the {@code gameplay} section of setup.yml (groups, switches, inert values, presets, recommended). */
class SetupGameplayTest {
    static final Map<String, Object> SCHEMA = new LinkedHashMap<>();
    static {
        SCHEMA.put("config.yml:snow.enabled", true);
        SCHEMA.put("config.yml:frost.enabled", true);
        SCHEMA.put("config.yml:cold.enabled", true);
        SCHEMA.put("config.yml:cold.damage", false);
        SCHEMA.put("config.yml:worlds", List.of("world"));
        SCHEMA.put("config.yml:radius", 16);
        SCHEMA.put("other.yml:mobs.enabled", true);
        SCHEMA.put("config.yml:menu.enabled", true);
    }
    static final Function<SetupDefinition.Target, Object> LOOKUP = t -> SCHEMA.get(t.file() + ":" + t.path());
    static SetupDefinition.Target t(String path) { return new SetupDefinition.Target("config.yml", path); }

    static final String GOOD = """
            version: 1
            intro: { en: "Hello" }
            gameplay:
              groups:
                - id: snow
                  label: { en: "Snow", de: "Schnee" }
                  description: { en: "Snow covers the land" }
                  recommended: true
                  switches: [ "snow.enabled", "config.yml:frost.enabled" ]
                - id: cold
                  label: { en: "Cold" }
                  switches: [ "cold.enabled", "cold.damage", "other.yml:mobs.enabled" ]
                  inert: { "config.yml:worlds": [] }
              presets:
                - id: decoration
                  label: { en: "Only snow" }
                  groups: [ snow ]
            """;
    static SetupDefinition parse(String text) throws SetupDefinition.Invalid { return SetupDefinition.parse(text, LOOKUP, p -> p.endsWith("password")); }
    private static String fails(String text) { return assertThrows(SetupDefinition.Invalid.class, () -> parse(text)).getMessage(); }

    @Test void givenGameplaySectionWhenParsedThenGroupsSwitchesInertAndPresetsAreRead() throws Exception {
        var g = parse(GOOD).gameplay();
        assertTrue(g.declared());
        assertEquals(List.of("snow", "cold"), g.groups().stream().map(SetupDefinition.Group::id).toList());
        assertEquals(List.of(t("snow.enabled"), t("frost.enabled"), t("cold.enabled"), t("cold.damage"),
                new SetupDefinition.Target("other.yml", "mobs.enabled")), List.copyOf(g.switches()));
        assertTrue(g.group("snow").recommended());
        assertFalse(g.group("cold").recommended());
        assertEquals("Schnee", SetupDefinition.text(g.group("snow").label(), "de"));
        assertEquals(List.of(), g.group("cold").inert().get(t("worlds")));
        assertEquals(List.of("snow"), g.preset("decoration").groups());
    }
    @Test void givenGameplayWhenNoQuestionsThenTheSetupIsStillValid() throws Exception {
        assertTrue(parse(GOOD).questions().isEmpty());
        assertTrue(fails("version: 1\nquestions: []").contains("no questions"));
    }
    @Test void givenOldSetupWithoutGameplayThenNothingIsDeclared() throws Exception {
        var d = SetupDefinition.parse(SetupDefinitionTest.GOOD, SetupDefinitionTest.LOOKUP, p -> false);
        assertFalse(d.gameplay().declared());
        assertSame(SetupDefinition.Gameplay.NONE, d.gameplay());
    }
    @Test void inertValuesSwitchEverythingOffAndSetInertTargets() throws Exception {
        var values = parse(GOOD).gameplay().inertValues();
        assertEquals(false, values.get(t("snow.enabled")));
        assertEquals(false, values.get(t("cold.damage")));
        assertEquals(false, values.get(new SetupDefinition.Target("other.yml", "mobs.enabled")));
        assertEquals(List.of(), values.get(t("worlds")));
        assertNull(values.get(t("menu.enabled")), "menus are not gameplay");
    }
    @Test void allRestoresJarDefaultsIncludingOptInExtrasAndInertTargets() throws Exception {
        var values = parse(GOOD).choice("all", LOOKUP);
        assertEquals(true, values.get(t("snow.enabled")));
        assertEquals(false, values.get(t("cold.damage")), "an opt-in extra stays as shipped");
        assertEquals(List.of("world"), values.get(t("worlds")));
    }
    @Test void recommendedPresetAndNoneChooseTheirGroups() throws Exception {
        var d = parse(GOOD);
        var recommended = d.choice("recommended", LOOKUP);
        assertEquals(true, recommended.get(t("snow.enabled")));
        assertEquals(false, recommended.get(t("cold.enabled")));
        assertEquals(List.of(), recommended.get(t("worlds")));
        assertEquals(d.choice("recommended", LOOKUP), d.choice("decoration", LOOKUP));
        assertEquals(d.gameplay().inertValues(), d.choice("NONE", LOOKUP));
        assertNull(d.choice("nope", LOOKUP));
    }
    @Test void recommendedAlsoAppliesRecommendedAnswersWhichWin() throws Exception {
        var d = parse(GOOD + """
                questions:
                  - id: cold
                    text: { en: "Cold?" }
                    type: choice
                    recommended: harsh
                    options:
                      - { id: mild, label: { en: "Mild" }, set: { "config.yml:radius": 8 } }
                      - { id: harsh, label: { en: "Harsh" }, set: { "config.yml:radius": 32, "config.yml:cold.enabled": true } }
                """);
        var values = d.choice("recommended", LOOKUP);
        assertEquals(32, values.get(t("radius")));
        assertEquals(true, values.get(t("cold.enabled")));
        assertNull(d.choice("all", LOOKUP).get(t("radius")), "all = shipped, no answers");
    }
    @Test void topLevelInertIsRestoredWhenAnyGroupIsOn() throws Exception {
        var d = parse(GOOD.replace("  presets:", "  inert: { \"radius\": 0 }\n  presets:"));
        assertEquals(0, d.gameplay().inertValues().get(t("radius")));
        assertEquals(16, d.choice("decoration", LOOKUP).get(t("radius")));
    }
    @Test void rejectsBrokenSections() {
        assertTrue(fails(GOOD.replace("\"snow.enabled\", ", "\"radius\", ")).contains("not a boolean"));
        assertTrue(fails(GOOD.replace("\"snow.enabled\", ", "\"nope.enabled\", ")).contains("unknown target"));
        assertTrue(fails(GOOD.replace("\"cold.enabled\", ", "\"snow.enabled\", ")).contains("twice"));
        assertTrue(fails(GOOD.replace("id: cold", "id: snow")).contains("duplicate group"));
        assertTrue(fails(GOOD.replace("id: decoration", "id: all")).contains("reserved"));
        assertTrue(fails(GOOD.replace("groups: [ snow ]", "groups: [ rain ]")).contains("unknown group"));
        assertTrue(fails(GOOD.replace("\"config.yml:worlds\": []", "\"config.yml:worlds\": 3")).contains("wrong type"));
        assertTrue(fails(GOOD.replace("label: { en: \"Cold\" }", "")).contains("text is missing"));
        assertTrue(fails(GOOD.replace("\"cold.enabled\", \"cold.damage\", \"other.yml:mobs.enabled\"", "")
                .replace("inert: { \"config.yml:worlds\": [] }", "")).contains("no switches"));
    }
    @Test void givenResourcesFolderWhenParsedThenTargetsAreCheckedAgainstTheFilesThere(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("config.yml"), "snow:\n  enabled: true\nworlds: [world]\n");
        Files.writeString(dir.resolve("setup.yml"), """
                {"version": 1, "gameplay": {"groups": [
                  {"id": "snow", "label": {"en": "Snow"}, "switches": ["snow.enabled"], "inert": {"worlds": []}}]}}
                """);
        var d = SetupDefinition.fromResources(dir);
        assertEquals(Set.of(t("snow.enabled")), d.gameplay().switches());
        assertEquals(Map.of(t("snow.enabled"), false, t("worlds"), List.of()), d.gameplay().inertValues());
        Files.writeString(dir.resolve("setup.yml"), Files.readString(dir.resolve("setup.yml")).replace("[\"snow.enabled\"]", "[\"snow\"]"));
        assertThrows(SetupDefinition.Invalid.class, () -> SetupDefinition.fromResources(dir));
    }
}
