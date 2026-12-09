package Vystorm.vystorm_core._uiMethods.settings;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 0.84.0: a running server drops one invalid question with one message, the rest of setup.yml (gameplay too) applies. */
class SetupLenientParseTest {
    /** Winter 1.32/1.33 on a server with one overworld: the world question had a single option. */
    static final String ONE_WORLD = """
            version: 1
            intro: { en: "Hello" }
            questions:
              - id: worlds
                text: { en: "Which worlds?" }
                type: choice
                options:
                  - id: world
                    label: { en: "world" }
                    set: { "config.yml:radius": 1 }
              - id: radius
                text: { en: "Radius" }
                type: number
                target: "config.yml:radius"
            gameplay:
              groups:
                - id: snow
                  label: { en: "Snow" }
                  switches: [ "enabled" ]
            """;

    private static SetupDefinition lenient(String text, List<String> dropped) throws SetupDefinition.Invalid {
        return SetupDefinition.parse(text, SetupDefinitionTest.LOOKUP, p -> p.endsWith("password"), dropped::add);
    }

    @Test void givenOneOptionQuestionWhenParsedOnAServerThenOnlyThatQuestionIsDroppedAndGameplayStays() throws Exception {
        List<String> dropped = new ArrayList<>();
        var d = lenient(ONE_WORLD, dropped);
        assertEquals(List.of("radius"), d.questions().stream().map(SetupDefinition.Question::id).toList());
        assertTrue(d.gameplay().declared());
        assertEquals(List.of("snow"), d.gameplay().groups().stream().map(SetupDefinition.Group::id).toList());
        assertEquals("Hello", SetupDefinition.text(d.intro(), "en"));
        assertEquals(1, dropped.size());
        assertTrue(dropped.getFirst().contains("question worlds"), dropped.getFirst());
        assertTrue(dropped.getFirst().contains("at least two options"), dropped.getFirst());
    }
    @Test void givenOneOptionQuestionWhenParsedStrictlyThenTheFileIsStillRejected() {
        var bad = assertThrows(SetupDefinition.Invalid.class, () -> SetupDefinition.parse(ONE_WORLD, SetupDefinitionTest.LOOKUP, p -> false));
        assertTrue(bad.getMessage().contains("at least two options"));
    }
    @Test void givenOtherPerQuestionErrorsThenEachIsDroppedWithItsOwnMessage() throws Exception {
        String text = SetupDefinitionTest.GOOD
                .replace("config.yml:radius", "config.yml:nope")             // unknown target
                .replace("target: \"config.yml:prefix\"", "target: \"config.yml:db.password\"") // secret
                + "  - just a string\n"
                + "  - id: cold\n    text: { en: \"again\" }\n    type: text\n    target: \"config.yml:prefix\"\n";
        List<String> dropped = new ArrayList<>();
        var d = lenient(text, dropped);
        assertEquals(List.of("cold"), d.questions().stream().map(SetupDefinition.Question::id).toList());
        assertEquals(4, dropped.size(), dropped.toString());
        assertTrue(dropped.get(0).startsWith("question radius") && dropped.get(0).contains("nope"), dropped.toString());
        assertTrue(dropped.get(1).startsWith("question prefix") && dropped.get(1).contains("secret"), dropped.toString());
        assertTrue(dropped.get(2).startsWith("question #4") && dropped.get(2).contains("not a mapping"), dropped.toString());
        assertTrue(dropped.get(3).startsWith("question cold") && dropped.get(3).contains("duplicate"), dropped.toString());
    }
    @Test void givenBrokenIntroOrTitleThenTheyAreDroppedNotTheFile() throws Exception {
        List<String> dropped = new ArrayList<>();
        var d = lenient(ONE_WORLD.replace("intro: { en: \"Hello\" }", "intro: []\ntitle: 5"), dropped);
        assertTrue(d.intro().isEmpty());
        assertTrue(d.title().isEmpty());
        assertTrue(d.gameplay().declared());
        assertEquals(3, dropped.size(), dropped.toString());
    }
    @Test void givenStructuralErrorsThenTheWholeFileIsStillRejected() {
        List<String> dropped = new ArrayList<>();
        assertThrows(SetupDefinition.Invalid.class, () -> lenient("questions: [", dropped));
        assertThrows(SetupDefinition.Invalid.class, () -> lenient(ONE_WORLD.replace("version: 1", "version: 2"), dropped));
        // an invalid gameplay section keeps rejecting the file: half a feature list must never be switched
        assertThrows(SetupDefinition.Invalid.class, () -> lenient(ONE_WORLD.replace("switches: [ \"enabled\" ]", "switches: [ \"nope\" ]"), dropped));
        assertTrue(dropped.isEmpty());
    }
    @Test void givenOnlyInvalidQuestionsAndNoGameplayThenTheFileIsRejected() {
        String noGameplay = ONE_WORLD.substring(0, ONE_WORLD.indexOf("  - id: radius"));
        var bad = assertThrows(SetupDefinition.Invalid.class, () -> lenient(noGameplay, new ArrayList<>()));
        assertTrue(bad.getMessage().contains("no valid questions"));
    }
}
