package Vystorm.vystorm_core.screen.internal;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.screen.ScreenProfile;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;
import Vystorm.vystorm_core.main;
import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.compat.dialog.DialogInput;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import Vystorm.vystorm_core.compat.dialog.DialogResponseView;
import Vystorm.vystorm_core.screen.Screens;
import org.bukkit.plugin.Plugin;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.mockito.ArgumentCaptor;

class ScreenSettingsTest {
    @Test void givenUnavailableScreenWhenUsingDialogThenAspectFovScaleAndResetWork() {
        var core = mock(Plugin.class);
        when(core.namespace()).thenReturn("core");
        var p = mock(Player.class);
        when(p.getPersistentDataContainer()).thenReturn(mock(PersistentDataContainer.class));
        var screens = mock(Screens.class);
        when(screens.displaySettings(p)).thenReturn(ScreenProfile.DEFAULT);
        var api = mock(API.class, RETURNS_DEEP_STUBS);
        try (var manager = mockStatic(Screens.class);
             var staticMain = mockStatic(main.class)) {
            manager.when(() -> Screens.of(core)).thenReturn(screens);
            staticMain.when(main::getApi).thenReturn(api);
            new ScreenSettings(core).fallback(p, null);
            var captured = ArgumentCaptor.forClass(DialogRequest.class);
            verify(api.dialogs()).open(eq(core), eq(p), captured.capture());
            var dialog = captured.getValue();
            assertEquals(java.util.List.of("aspect", "fov", "scale"), dialog.inputs().stream().map(DialogInput::key).toList());
            var answer = mock(DialogResponseView.class);
            when(answer.getText("aspect")).thenReturn("21:9");
            when(answer.getFloat("fov")).thenReturn(85f);
            when(answer.getFloat("scale")).thenReturn(125f);
            dialog.buttons().getFirst().action().accept(p, answer);
            verify(screens).saveProfile(p, new ScreenProfile(21.0 / 9, 85, 1.25));
            dialog.buttons().getLast().action().accept(p, answer);
            verify(screens).saveProfile(p, ScreenProfile.DEFAULT);
        }
    }

    @Test void givenBackgroundClicks_thenStyleAndDarknessSavedPerPlayer() {
        var core = mock(Plugin.class);
        when(core.namespace()).thenReturn("vystorm_core");
        when(core.getName()).thenReturn("vystorm_core");
        var p = mock(Player.class);
        var data = mock(PersistentDataContainer.class);
        when(p.getPersistentDataContainer()).thenReturn(data);
        try (var lang = mockStatic(Vystorm.vystorm_core.lang.Localization.class, RETURNS_DEEP_STUBS)) {
            var settings = new ScreenSettings(core);
            assertTrue(settings.chooseBackground(p, "background:see-through"));
            verify(data).set(eq(new org.bukkit.NamespacedKey("vystorm_core", "pref." + ScreenBackground.STYLE)), eq(org.bukkit.persistence.PersistentDataType.STRING), eq("see-through"));
            assertTrue(settings.chooseBackground(p, "darkness:2"));
            verify(data).set(eq(new org.bukkit.NamespacedKey("vystorm_core", "pref." + ScreenBackground.LEVEL)), eq(org.bukkit.persistence.PersistentDataType.DOUBLE), eq(2.0));
            assertTrue(settings.chooseBackground(p, "background:dark"));
            verify(data).set(eq(new org.bukkit.NamespacedKey("vystorm_core", "pref." + ScreenBackground.STYLE)), eq(org.bukkit.persistence.PersistentDataType.STRING), eq("dark"));
            assertFalse(settings.chooseBackground(p, "fov+"));
        }
    }

    @Test void givenPointerClicks_thenChoiceSavedAndRowShowsIt() {
        var core = mock(Plugin.class);
        when(core.namespace()).thenReturn("vystorm_core");
        when(core.getName()).thenReturn("vystorm_core");
        var p = mock(Player.class);
        var data = mock(PersistentDataContainer.class);
        when(p.getPersistentDataContainer()).thenReturn(data);
        var key = new org.bukkit.NamespacedKey("vystorm_core", "pref." + ScreenPointerPref.KEY);
        try (var lang = mockStatic(Vystorm.vystorm_core.lang.Localization.class, RETURNS_DEEP_STUBS)) {
            var settings = new ScreenSettings(core);
            assertTrue(settings.choosePointer(p, "pointer:mirror"));
            verify(data).set(eq(key), eq(org.bukkit.persistence.PersistentDataType.STRING), eq("inverted"));
            assertTrue(settings.choosePointer(p, "pointer:shader"));
            verify(data).set(eq(key), eq(org.bukkit.persistence.PersistentDataType.STRING), eq("shader"));
            assertFalse(settings.choosePointer(p, "pointer:sideways"));
            assertFalse(settings.choosePointer(p, "background:dark"));
            when(data.get(eq(key), eq(org.bukkit.persistence.PersistentDataType.STRING))).thenReturn("auto-mirror");
            var layout = settings.layout(p, ScreenProfile.DEFAULT);
            assertTrue(layout.widgets().stream().filter(w -> w.id().equals("pointer:auto")).findFirst().orElseThrow().selected(),
                    "auto-mirror shows as Auto");
            assertFalse(layout.widgets().stream().filter(w -> w.id().equals("pointer:mirror")).findFirst().orElseThrow().selected());
            // the row stays inside the panel, above the hint
            var row = layout.widgets().stream().filter(w -> w.id().equals("pointer:auto")).findFirst().orElseThrow();
            var hint = layout.widgets().stream().filter(w -> w.id().equals("hint")).findFirst().orElseThrow();
            assertTrue(row.v() + row.height() <= hint.v(), "pointer row overlaps the hint");
        }
    }

    @Test void givenPresetClick_thenAspectChanges() {
        ScreenProfile next = ScreenSettings.apply(ScreenProfile.DEFAULT, "aspect:3");
        assertEquals(21.0 / 9, next.aspect(), 1e-9);
        assertEquals("21:9", ScreenSettings.aspectText(next.aspect()));
    }

    @Test void givenFovAndScaleClicks_thenSteppedAndClamped() {
        ScreenProfile p = ScreenProfile.DEFAULT;
        assertEquals(75, ScreenSettings.apply(p, "fov+").fov());
        assertEquals(1.1, ScreenSettings.apply(p, "scale+").scale(), 1e-9);
        ScreenProfile max = new ScreenProfile(16.0 / 9, ScreenProfile.MAX_FOV, ScreenProfile.MAX_SCALE);
        assertEquals(ScreenProfile.MAX_FOV, ScreenSettings.apply(max, "fov+").fov());
        assertEquals(ScreenProfile.MAX_SCALE, ScreenSettings.apply(max, "scale+").scale(), 1e-9);
    }

    @Test void givenOtherClicks_thenNoChange() {
        assertNull(ScreenSettings.apply(ScreenProfile.DEFAULT, "done"));
        assertNull(ScreenSettings.apply(ScreenProfile.DEFAULT, null));
    }

    @Test void givenOwnResolution_thenParsedOrRejected() {
        assertEquals(3840.0 / 1009, ScreenProfile.parseResolution("3840x1009"), 1e-9);
        assertEquals(16.0 / 9, ScreenProfile.parseResolution(" 1920 × 1080 "), 1e-9);
        assertEquals(3840.0 / 1009, ScreenProfile.parseResolution("3840 1009"), 1e-9);
        assertNull(ScreenProfile.parseResolution("wide"));
        assertNull(ScreenProfile.parseResolution("0x100"));
        assertEquals("3.81:1", ScreenSettings.aspectText(3840.0 / 1009));
    }

    @Test void givenProfile_thenViewSizeFollowsFovAndAspect() {
        ScreenProfile p = new ScreenProfile(2.0, 90, 1.0);
        assertEquals(2.0, p.viewHeight(), 1e-9);
        assertEquals(4.0, p.viewWidth(), 1e-9);
        assertEquals(ScreenProfile.MAX_ASPECT, new ScreenProfile(99, 70, 1).aspect(), 1e-9);
    }
}
