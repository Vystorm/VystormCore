package Vystorm.vystorm_core.screen.internal;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.screen.internal.ScreenPointerPref.Choice;
import org.junit.jupiter.api.Test;

class ScreenPointerPrefTest {
    @Test void givenStoredValues_thenNormalizedWithOldDetectionValuesAsAutoMirror() {
        assertEquals("auto", ScreenPointerPref.normalize(null));
        assertEquals("auto", ScreenPointerPref.normalize("auto"));
        assertEquals("auto", ScreenPointerPref.normalize("nonsense"));
        assertEquals("auto-mirror", ScreenPointerPref.normalize("auto-mirror"));
        assertEquals("auto-mirror", ScreenPointerPref.normalize("mirror"), "stored by the detection before 0.88.2");
        assertEquals("auto-mirror", ScreenPointerPref.normalize("follow"), "stored by the 0.76 detection");
        assertEquals("shader", ScreenPointerPref.normalize("shader"));
        assertEquals("inverted", ScreenPointerPref.normalize("inverted"));
    }

    @Test void givenOwnChoice_thenNeverDetected() {
        assertTrue(ScreenPointerPref.detects("auto"));
        assertTrue(ScreenPointerPref.detects("auto-mirror"));
        assertTrue(ScreenPointerPref.detects("mirror"));
        assertFalse(ScreenPointerPref.detects("shader"));
        assertFalse(ScreenPointerPref.detects("inverted"));
    }

    @Test void givenValues_thenMirroredOnlyForBothInversions() {
        assertFalse(ScreenPointerPref.mirrors("auto"));
        assertFalse(ScreenPointerPref.mirrors("shader"));
        assertTrue(ScreenPointerPref.mirrors("auto-mirror"));
        assertTrue(ScreenPointerPref.mirrors("inverted"));
        assertTrue(ScreenPointerPref.mirrors("follow"));
    }

    @Test void givenShaderCommandWords_thenStandardIsNormalAndShaderIsTheInvertedShaderPackMode() {
        // /screen shader (0.88.2, T-783): named after what each mode is for
        assertEquals(Choice.AUTO, ScreenPointerPref.parseShaderWord("auto"));
        assertEquals(Choice.SHADER, ScreenPointerPref.parseShaderWord("standard"));
        assertEquals(Choice.SHADER, ScreenPointerPref.parseShaderWord("normal"));
        for (String inverted : new String[] { "shader", "Shader", "inverted", "mirror", "invertiert", "umgekehrt" })
            assertEquals(Choice.MIRROR, ScreenPointerPref.parseShaderWord(inverted), inverted);
        assertNull(ScreenPointerPref.parseShaderWord("follow2"));
        // the hidden 0.88.1 /screen pointer keeps its meanings: "shader" there is the normal pointer
        assertEquals(Choice.SHADER, ScreenPointerPref.parse("shader"));
        assertEquals(Choice.MIRROR, ScreenPointerPref.parse("mirror"));
        assertEquals(Choice.MIRROR, ScreenPointerPref.parse("follow"));
        assertEquals(Choice.AUTO, ScreenPointerPref.parse("auto"));
        // what players are told (same words as /screen shader)
        assertEquals("auto", ScreenPointerPref.shownMode("auto"));
        assertEquals("auto (shader)", ScreenPointerPref.shownMode("mirror"));
        assertEquals("standard", ScreenPointerPref.shownMode("shader"));
        assertEquals("shader", ScreenPointerPref.shownMode("inverted"));
    }

    @Test void givenChoices_thenStoredValuesAndDisplayedChoice() {
        assertEquals("shader", ScreenPointerPref.store(Choice.SHADER, "auto-mirror"));
        assertEquals("inverted", ScreenPointerPref.store(Choice.MIRROR, "auto"));
        assertEquals("auto", ScreenPointerPref.store(Choice.AUTO, "inverted"));
        assertEquals("auto-mirror", ScreenPointerPref.store(Choice.AUTO, "auto-mirror"), "Auto again keeps what auto found");
        assertEquals(Choice.AUTO, ScreenPointerPref.choice("auto-mirror"));
        assertEquals(Choice.MIRROR, ScreenPointerPref.choice("inverted"));
        assertEquals(Choice.SHADER, ScreenPointerPref.choice("shader"));
        for (Choice c : Choice.values()) assertEquals(c, ScreenPointerPref.parse(c.key()));
        assertEquals(Choice.MIRROR, ScreenPointerPref.parse("follow"));
        assertEquals(Choice.MIRROR, ScreenPointerPref.parse("Invertiert"));
        assertNull(ScreenPointerPref.parse("sideways"));
    }
}
