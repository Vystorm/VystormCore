package Vystorm.vystorm_core.compat.internal;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.screen.internal.ScreenRuntime;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 0.84.0: dialog body lines leave room for the renderer's padding and pixel-snapped text scale. */
class ScreenDialogsWrapTest {
    @Test void givenLongSetupIntroWhenWrappedThenNoLineFillsMoreThanTheSafeShareOfTheWidth() {
        double width = 1.84, line = 0.04;   // dialog body at scale 1 (w 2.0 minus two margins)
        double perPx = (1.0 / 40) * (line / 0.25 * 0.8);
        String text = "Gameplay features of VystormLocks start switched off. Choose which ones should run; menus and admin tools already work.";
        List<String> lines = ScreenDialogs.wrap(text, width, line);
        assertTrue(lines.size() >= 2, lines.toString());
        for (String l : lines) assertTrue(ScreenRuntime.textWidth(l) * perPx <= width * ScreenDialogs.WRAP_SHARE + 1e-9, l);
        assertEquals(text, String.join(" ", lines));
    }

    @Test void givenAPixelStepWhenWrappedThenLinesFitAtTheSnappedScaleTheRuntimeDraws() {
        double width = 1.84, line = 0.04;
        String text = "Gameplay features of Vystorm Rails start switched off. Choose which ones should run; menus and admin tools already work.";
        for (double step : new double[] { 0.0021, 0.0029, 0.0037, 0.0052 }) {
            List<String> lines = ScreenDialogs.wrap(text, width, line, step);
            for (String l : lines) assertTrue(ScreenRuntime.naturalTextWidth(l, line, step) <= width * ScreenDialogs.WRAP_SHARE + 1e-9, step + ": " + l);
            assertEquals(text, String.join(" ", lines));
        }
    }
}
