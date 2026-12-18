package Vystorm.vystorm_core._uiMethods.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 0.85.4: Core's own setup asks for the menu style and the menu item; statistics are only switched off in config.yml. */
class CoreSetupQuestionsTest {
    private static SetupDefinition core() throws Exception { return SetupDefinition.fromResources(Path.of("src/main/resources")); }

    private static Object set(SetupDefinition.Question q, String option, String path) {
        return q.option(option).set().get(new SetupDefinition.Target("config.yml", path));
    }

    @Test
    void givenCoreSetup_whenRead_thenStatisticsAreNotAskedButMenusAre() throws Exception {
        List<String> ids = core().questions().stream().map(SetupDefinition.Question::id).toList();
        assertFalse(ids.contains("metrics"), ids.toString());
        assertEquals(List.of("server-name", "updates", "notify", "menu-style", "menu-item", "review", "pack-address"), ids);
    }

    @Test
    void givenTheMenuQuestions_whenAnswered_thenTheyWriteTheScreenAndItemSwitches() throws Exception {
        SetupDefinition setup = core();
        SetupDefinition.Question style = setup.questions().stream().filter(q -> q.id().equals("menu-style")).findFirst().orElseThrow();
        SetupDefinition.Question item = setup.questions().stream().filter(q -> q.id().equals("menu-item")).findFirst().orElseThrow();
        assertEquals(true, set(style, "shader", "screens.enabled"));
        assertEquals(false, set(style, "chest", "screens.enabled"));
        assertEquals("shader", style.recommended());
        assertEquals(true, set(item, "on", "hub.item.enabled"));
        assertEquals(false, set(item, "off", "hub.item.enabled"));
    }
}
