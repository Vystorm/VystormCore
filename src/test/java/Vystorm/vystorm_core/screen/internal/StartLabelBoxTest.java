package Vystorm.vystorm_core.screen.internal;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.screen.ScreenWidget;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;

/** 0.89.0: a box sized with {@link ScreenRuntime#startLabelBox} shows its start-aligned text whole (Worlds "Generat…" at 480 px). */
class StartLabelBoxTest {

    @Test
    void boxSizedToTheTextNeverEllipsizesIt() {
        // line heights and pixel steps of the gui-matrix windows (small to large) and of no snapping at all
        double[] heights = {0.025, 0.03, 0.035, 0.045, 0.06};
        double[] steps = {0, 0.004, 0.006, 0.0083, 0.0125, 0.017};
        for (String key : List.of("Generator", "Type", "Group", "Inventory group", "Schwierigkeit", "Ancient debris", "W")) {
            for (double h : heights) for (double step : steps) {
                double t = ScreenRuntime.naturalTextWidth(key, h, step);
                ScreenWidget w = ScreenWidget.label("k", 0.1, 0.1, ScreenRuntime.startLabelBox(t), h, Component.text(key))
                        .withAlign(ScreenWidget.Align.START);
                List<ScreenWidget> all = List.of(w);
                double scale = ScreenRuntime.fittedScale(w, ScreenRuntime.fitLimit(w, all, step, false, false), step, false, false);
                double drawn = ScreenRuntime.blockAdvance(Component.text(key)) * ScreenRuntime.PIXEL * scale;
                assertTrue(drawn <= ScreenRuntime.availableWidth(w, all, step, false, false) + 1e-9,
                        key + " h=" + h + " step=" + step + " drawn " + drawn + " room " + ScreenRuntime.availableWidth(w, all, step, false, false));
            }
        }
    }

    @Test
    void boxAddsBothPaddings() {
        assertEquals(0, ScreenRuntime.startLabelBox(0));
        assertEquals(0.09 / 0.9, ScreenRuntime.startLabelBox(0.09), 1e-12);         // small box: 5% padding each side
        assertEquals(0.5 + 0.04, ScreenRuntime.startLabelBox(0.5), 1e-12);          // wide box: the 0.02 cap each side
        assertTrue(ScreenRuntime.startLabelBox(0.2) > 0.2);
    }
}
