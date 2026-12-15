package Vystorm.vystorm_core._uiMethods.settings;

import static org.junit.jupiter.api.Assertions.*;

import java.util.LinkedHashMap;
import org.junit.jupiter.api.Test;

/** ConfigEditor.set takes text or numbers from callers such as an assistant and turns them into what the option needs. */
class ConfigEditorFitTest {
    @Test
    void textAndNumbersFitEachKind() {
        Setting toggle = Setting.toggle("a", "A", "", p -> true, (p, v) -> null);
        Setting number = Setting.number("b", "B", "", 0, 50, 1, p -> 0.0, (p, v) -> null);
        LinkedHashMap<String, String> options = new LinkedHashMap<>();
        options.put("low", "Low");
        options.put("high", "High");
        Setting choice = Setting.choice("c", "C", "", options, p -> "low", (p, v) -> null);
        Setting text = Setting.text("d", "D", "", 32, p -> "", (p, v) -> null);
        assertEquals(Boolean.TRUE, ConfigEditorService.fit(toggle, "on"));
        assertEquals(Boolean.FALSE, ConfigEditorService.fit(toggle, "false"));
        assertEquals(5.0, ConfigEditorService.fit(number, "5"));
        assertEquals(7, ConfigEditorService.fit(number, 7));
        assertEquals("high", ConfigEditorService.fit(choice, "HIGH"));
        assertEquals("5", ConfigEditorService.fit(text, 5));
        assertEquals("nope", ConfigEditorService.fit(number, "nope"), "not a number stays and is refused by the editor");
        assertNull(SettingsRegistry.coerce(number, ConfigEditorService.fit(number, "nope")));
    }
}
