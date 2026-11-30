package Vystorm.vystorm_core.screen.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * 0.73.1: Purpur 26.3 stores the client input before it fires PlayerToggleSneakEvent and skips only setShiftKeyDown
 * when the event is cancelled. A cancelled release left the server sneaking for good ("shift lock", every right click a
 * sneak click), so the screen listener must never cancel the toggle.
 */
class ScreenListenerSneakTest {
    private final ScreenRuntime runtime = mock(ScreenRuntime.class);

    @AfterEach void uninstall() { ScreenRuntime.install(null); }

    private PlayerToggleSneakEvent fire(Player p, boolean sneaking) {
        ScreenRuntime.install(runtime);
        PlayerToggleSneakEvent e = new PlayerToggleSneakEvent(p, sneaking);
        new ScreenListener().sneak(e);
        return e;
    }

    @Test void givenOpenScreen_whenShiftReleased_thenToggleNotCancelled() {
        Player p = mock(Player.class);
        when(runtime.onSneak(p, false)).thenReturn(true);   // the screen handled it
        PlayerToggleSneakEvent release = fire(p, false);
        verify(runtime).onSneak(p, false);
        assertFalse(release.isCancelled(), "a cancelled release keeps the server sneaking after the screen");
    }

    @Test void givenOpenScreen_whenShiftPressed_thenScreenToldAndToggleNotCancelled() {
        Player p = mock(Player.class);
        when(runtime.onSneak(p, true)).thenReturn(true);    // closes the screen
        PlayerToggleSneakEvent press = fire(p, true);
        verify(runtime).onSneak(p, true);
        assertFalse(press.isCancelled(), "a cancelled press leaves the client sneaking and the server not");
    }
}
