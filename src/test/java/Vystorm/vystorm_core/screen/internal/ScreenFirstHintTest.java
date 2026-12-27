package Vystorm.vystorm_core.screen.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.HashMap;
import java.util.Map;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

/** T-785 (0.88.2): the Display tip at the first screen menu. */
class ScreenFirstHintTest {
    private final Map<NamespacedKey, Object> stored = new HashMap<>();

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private Player player() {
        var p = mock(Player.class);
        var data = mock(PersistentDataContainer.class);
        when(p.getPersistentDataContainer()).thenReturn(data);
        when(data.get(any(NamespacedKey.class), any(PersistentDataType.class))).thenAnswer(a -> stored.get(a.getArgument(0)));
        doAnswer(a -> { stored.put(a.getArgument(0), a.getArgument(2)); return null; })
                .when(data).set(any(NamespacedKey.class), any(PersistentDataType.class), any());
        return p;
    }

    private static Plugin core() {
        var core = mock(Plugin.class);
        when(core.namespace()).thenReturn("vystorm_core");
        when(core.getName()).thenReturn("vystorm_core");
        return core;
    }

    @Test void givenFirstOpen_thenShownOnceAndNeverAgain() {
        var core = core();
        var p = player();
        try (var lang = mockStatic(Vystorm.vystorm_core.lang.Localization.class, RETURNS_DEEP_STUBS)) {
            assertTrue(ScreenFirstHint.offer(core, p, true));
            assertFalse(ScreenFirstHint.offer(core, p, true), "a second menu gets no second line");
            assertFalse(ScreenFirstHint.offer(core, p, true));
            verify(Vystorm.vystorm_core.lang.Localization.get().core(), times(1)).send(p, "screen.first-hint");
            assertEquals((byte) 1, stored.get(new NamespacedKey("vystorm_core", "pref." + ScreenFirstHint.PREF)));
        }
    }

    @Test void givenSwitchedOff_thenNothingSentAndNothingStored() {
        var core = core();
        var p = player();
        try (var lang = mockStatic(Vystorm.vystorm_core.lang.Localization.class, RETURNS_DEEP_STUBS)) {
            assertFalse(ScreenFirstHint.offer(core, p, false));
            verify(Vystorm.vystorm_core.lang.Localization.get().core(), never()).send(any(Player.class), anyString());
            assertTrue(stored.isEmpty(), "switched on later, the player still gets it once");
            assertTrue(ScreenFirstHint.offer(core, p, true));
        }
    }

    @Test void givenEnglishBundle_thenTheTipLinksToDisplayAndNamesTheBrand() {
        var text = Vystorm.vystorm_core.lang.Localization.get().core().raw("en", "screen.first-hint");
        assertTrue(text.contains("<click:run_command:'/screen settings'>"), text);
        assertTrue(text.contains("Vystorm"), "{brand} filled: " + text);
        for (String code : java.util.List.of("de", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el")) {
            var local = Vystorm.vystorm_core.lang.Localization.get().core().translation(code, "screen.first-hint").orElseThrow();
            assertNotEquals(text, local.toString(), code + " is translated");
            assertTrue(local.toString().contains("/screen settings"), code);
        }
    }
}
