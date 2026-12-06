package Vystorm.vystorm_core.screen.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ScreenDispatchTest {

    @Test
    void givenProviderQuestion_whenAsked_thenRunsAsPluginCodeAndReturnsItsAnswer() {
        assertFalse(ScreenDispatch.active());
        boolean[] seen = new boolean[1];
        int width = ScreenDispatch.ask(() -> { seen[0] = ScreenDispatch.active(); return 3; });
        assertEquals(3, width);
        assertTrue(seen[0], "a provider's own protection probe must not be stopped by the screen world guard");
        assertFalse(ScreenDispatch.active());
    }

    @Test
    void givenThrowingProvider_whenAsked_thenDepthIsRestored() {
        assertThrows(IllegalStateException.class, () -> ScreenDispatch.ask(() -> { throw new IllegalStateException(); }));
        assertFalse(ScreenDispatch.active());
    }
}
