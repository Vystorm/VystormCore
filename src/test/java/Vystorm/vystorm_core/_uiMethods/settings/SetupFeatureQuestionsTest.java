package Vystorm.vystorm_core._uiMethods.settings;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 0.84.0 follow-up: after the Features step the setup leaves out questions the choice already answered, the plugin is
 * named by its display name, and only plugins with world-generation groups mention new chunks. Checked against a copy
 * of Vystorm Rails' setup.yml and config.yml (src/test/resources/setup/rails).
 */
class SetupFeatureQuestionsTest {
    static SetupDefinition rails() throws Exception { return SetupDefinition.fromResources(Path.of("src/test/resources/setup/rails")); }
    static java.util.function.Function<SetupDefinition.Target, Object> railsDefaults() {
        var yaml = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(Path.of("src/test/resources/setup/rails/config.yml").toFile());
        return t -> yaml.isConfigurationSection(t.path()) ? null : yaml.get(t.path());
    }
    static List<String> ids(List<SetupDefinition.Question> questions) { return questions.stream().map(SetupDefinition.Question::id).toList(); }

    @Test void givenRailsWhenNothingIsChosenThenOnlyQuestionsAboutOtherValuesRemain() throws Exception {
        // speed.cap and collisions.mob-damage are no gameplay targets; everything else belongs to an OFF group
        assertEquals(List.of("speed", "mob-damage"), ids(rails().questionsFor(Set.of())));
    }

    @Test void givenRailsWhenEverythingIsOnThenPlainOnOffQuestionsOfThoseSwitchesAreLeftOut() throws Exception {
        var d = rails();
        var all = d.gameplay().groupsOf(SetupDefinition.ALL);
        // trains/routing/mobs/freight/fares only repeat a switch the Features step turned on; mob-pickup sets an
        // inert value (not a switch), so it is still a real question
        assertEquals(List.of("speed", "mob-pickup", "mob-damage"), ids(d.questionsFor(all)));
    }

    @Test void givenRailsWhenOnlySpeedIsChosenThenQuestionsOfOffGroupsAreLeftOut() throws Exception {
        assertEquals(List.of("speed", "mob-damage"), ids(rails().questionsFor(Set.of("speed"))));
        assertEquals(List.of("speed", "mob-pickup", "mob-damage"), ids(rails().questionsFor(Set.of("collisions"))));
    }

    @Test void givenRailsWhenTheFilteredSetupIsBuiltThenNumberingAndPreviewUseOnlyTheKeptQuestions() throws Exception {
        var d = rails();
        var asked = d.forFeatures(Set.of());
        assertEquals(2, asked.questions().size());
        assertEquals(d.gameplay(), asked.gameplay());
        assertSame(d, d.forFeatures(null), "no choice: unchanged");
    }

    @Test void givenRailsWhenRecommendedFromTheConsoleThenAGroupThatIsNotRecommendedStaysOff() throws Exception {
        var d = rails();
        var values = d.choice(SetupDefinition.RECOMMENDED, railsDefaults());
        // fares is not a recommended group; its question recommends "on" but must not switch it on again
        assertEquals(Boolean.FALSE, values.get(new SetupDefinition.Target("config.yml", "fares.enabled")));
        assertEquals(Boolean.TRUE, values.get(new SetupDefinition.Target("config.yml", "trains.enabled")));
        assertEquals(1.5, values.get(new SetupDefinition.Target("config.yml", "speed.cap")), "recommended answers of kept questions still apply");
    }

    @Test void givenASetupWithoutGameplayWhenFilteredThenEveryQuestionStays() throws Exception {
        var d = SetupDefinition.parse("""
                version: 1
                questions:
                  - id: snow
                    text: { en: "Snow?" }
                    type: choice
                    options:
                      - { id: on, label: { en: "On" }, set: { "config.yml:snow.enabled": true } }
                      - { id: off, label: { en: "Off" }, set: { "config.yml:snow.enabled": false } }
                """.replace("id: on,", "id: 'on',").replace("id: off,", "id: 'off',"), SetupGameplayTest.LOOKUP, path -> false);
        assertEquals(List.of("snow"), ids(d.questionsFor(Set.of())));
    }

    @Test void givenGroupsWhenWorldIsDeclaredThenOnlyThoseChangeTheWorld() throws Exception {
        assertFalse(rails().gameplay().changesWorld(), "Rails changes no world generation");
        var d = SetupDefinition.parse("""
                version: 1
                gameplay:
                  groups:
                    - id: snow
                      label: { en: "Snow" }
                      world: true
                      switches: [ "snow.enabled" ]
                    - id: cold
                      label: { en: "Cold" }
                      switches: [ "cold.enabled" ]
                """, SetupGameplayTest.LOOKUP, path -> false);
        assertTrue(d.gameplay().group("snow").world());
        assertFalse(d.gameplay().group("cold").world(), "default false");
        assertTrue(d.gameplay().changesWorld());
        assertThrows(SetupDefinition.Invalid.class, () -> SetupDefinition.parse("""
                version: 1
                gameplay:
                  groups:
                    - id: snow
                      label: { en: "Snow" }
                      world: "maybe"
                      switches: [ "snow.enabled" ]
                """, SetupGameplayTest.LOOKUP, path -> false));
    }

    @Test void givenPluginNamesWhenShownThenTheyAreReadable() throws Exception {
        assertEquals("Vystorm Rails", SetupDefinition.prettyName("VystormRails"));
        assertEquals("Vystorm Rails", SetupDefinition.prettyName("vystorm-rails"));
        assertEquals("Vystorm Core", SetupDefinition.prettyName("vystorm_core"));
        assertEquals("XP Vault Economy", SetupDefinition.prettyName("XPVaultEconomy"));
        assertEquals("Insomenia", SetupDefinition.prettyName("insomenia"));
        assertEquals("Vystorm Rails", rails().displayName("VystormRails", "de"), "no title: prettified plugin.yml name");
        var titled = SetupDefinition.parse("""
                version: 1
                title: { en: "Winter", de: "Winter kommt" }
                gameplay:
                  groups:
                    - id: snow
                      label: { en: "Snow" }
                      switches: [ "snow.enabled" ]
                """, SetupGameplayTest.LOOKUP, path -> false);
        assertEquals("Winter kommt", titled.displayName("WinterIsComing", "de"));
        assertEquals("Winter", titled.displayName("WinterIsComing", "fr"));
        var plain = SetupDefinition.parse("""
                version: 1
                title: "Snowy"
                gameplay:
                  groups:
                    - id: snow
                      label: { en: "Snow" }
                      switches: [ "snow.enabled" ]
                """, SetupGameplayTest.LOOKUP, path -> false);
        assertEquals("Snowy", plain.displayName("X", "de"));
    }
}
