package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core._uiMethods.autoGui.MenuEntryView;
import Vystorm.vystorm_core.screen.ScreenLayout;
import Vystorm.vystorm_core.screen.ScreenProfile;
import Vystorm.vystorm_core.screen.ScreenWidget;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ScreenPointerSimulationTest {
    private static final int SESSIONS = 3000;
    private static final ScreenProfile PROFILE = ScreenProfile.DEFAULT;

    private static ScreenLayout menu() {
        var metrics = MenuScreen.Metrics.of(PROFILE);
        var rows = new ArrayList<MenuScreen.Row>();
        MenuScreen.addSection(rows, Component.text("Tools"), IntStream.range(0, 6)
                .mapToObj(i -> new MenuEntryView("p:" + i, "Tool", null, "", "")).toList(), metrics.columns());
        return new MenuScreen(null, null).layout(null, rows, metrics, 0, Component.empty());
    }

    private static ScreenLayout chest() {
        var slots = IntStream.range(0, 54).mapToObj(i -> new InventoryScreenLayout.Slot(i, Material.STONE,
                Component.text("Stone"), List.of(), 1, false)).toList();
        return InventoryScreenLayout.layout(Component.empty(), slots, 9, PROFILE, Component.empty(), Component.empty()).layout();
    }

    private static ScreenLayout terminal() {
        var f = TerminalLayout.frame(PROFILE, false);
        var rects = new ArrayList<>(List.of(f.chest(), f.close(), f.category(), f.search(), f.sort(),
                f.scrollArrow(false), f.scrollArrow(true), f.scrollbar(), f.pager(false), f.pager(true)));
        for (int i = 0; i < 6; i++) rects.add(f.side(i));
        for (int i = 0; i < 45; i++) rects.add(f.stockCell(i));
        for (int i = 0; i < 36; i++) rects.add(f.playerCell(i));
        var buttons = new ArrayList<ScreenWidget>();
        for (var r : rects) buttons.add(ScreenWidget.button("b" + buttons.size(), r.x(), r.y(), r.w(), r.h(), ""));
        return new ScreenLayout(f.width(), f.height(), buttons);
    }

    private static boolean click(ScreenPointerFlip detector, ScreenLayout layout, double[] real, double[] mirror) {
        return detector.click(layout, layout.widgets(), real[0], real[1], mirror[0], mirror[1],
                layout.hit(real[0], real[1]).map(ScreenWidget::id).orElse(null));
    }

    @Test void fourClicksOnePixelOutsideFourteenPixelArrow() {
        var layout = new ScreenLayout(320, 240, List.of(ScreenWidget.button("arrow", 20, 40, 14, 14, ""),
                ScreenWidget.button("opposite", 280, 180, 32, 32, "")));
        var detector = new ScreenPointerFlip();
        for (int i = 0; i < 4; i++) assertFalse(click(detector, layout,
                new double[]{35 - 160, 120 - 47}, new double[]{160 - 35, 47 - 120}));
    }

    @Test void normalMenu() { check("menu", menu(), false); }
    @Test void normalChest() { check("chest", chest(), false); }
    @Test void normalTerminal() { check("terminal", terminal(), false); }
    @Test void mirroredMenu() { check("menu", menu(), true); }
    // 0.88.2 reverse detection: the session reads the mirrored point; the player has or no longer has the shader pack
    @Test void invertedReadingStillShaderPackMenu() { check("menu", menu(), true, true); }
    @Test void invertedReadingStillShaderPackChest() { check("chest", chest(), true, true); }
    @Test void invertedReadingStillShaderPackTerminal() { check("terminal", terminal(), true, true); }
    @Test void invertedReadingPackTurnedOffMenu() { check("menu", menu(), false, true); }

    private static void check(String name, ScreenLayout layout, boolean mirrored) { check(name, layout, mirrored, false); }

    /** {@code readMirrored}: the session already reads the mirrored point and watches for the normal one. */
    private static void check(String name, ScreenLayout layout, boolean mirrored, boolean readMirrored) {
        var targets = layout.widgets().stream().filter(ScreenWidget::clickable).toList();
        var random = new Random(780076L);
        int switches = 0;
        for (int session = 0; session < SESSIONS; session++) {
            var detector = new ScreenPointerFlip();
            boolean switched = false;
            for (int i = 0; i < (mirrored != readMirrored ? 12 : 20); i++) {
                double u, v;
                if (random.nextDouble() < .05) {
                    do {
                        u = (random.nextDouble() - .5) * layout.width();
                        v = (random.nextDouble() - .5) * layout.height();
                    } while (layout.hit(u, v).isPresent());
                } else {
                    var w = targets.get(random.nextInt(targets.size()));
                    u = w.u() + random.nextDouble() * w.width() - layout.width() / 2
                            + random.nextGaussian() * .02 * layout.width();
                    v = layout.height() / 2 - w.v() - random.nextDouble() * w.height()
                            + random.nextGaussian() * .02 * layout.height();
                }
                // Level anchor, distance 1. Invert the projection of the fixed glyph tip for a shader-pack aim.
                double yaw = u, pitch = -v;
                if (mirrored) {
                    double horizontal = Math.hypot(1, ScreenGeometry.TIP_RIGHT);
                    double length = Math.hypot(horizontal, ScreenGeometry.TIP_UP);
                    double turn = Math.asin(u * length / (Math.sqrt(1 + u*u + v*v) * horizontal));
                    yaw = Math.atan(ScreenGeometry.TIP_RIGHT) - turn;
                    pitch = Math.atan(v) - Math.atan2(ScreenGeometry.TIP_UP, horizontal * Math.cos(turn));
                }
                float y = (float) Math.toDegrees(yaw), p = (float) Math.toDegrees(pitch);
                var real = ScreenGeometry.pinnedPoint(0, 0, y, p, 1).orElseThrow();
                var mirror = ScreenGeometry.unshadedPoint(0, 0, y, p, 1).orElseThrow();
                switched |= readMirrored ? click(detector, layout, mirror, real) : click(detector, layout, real, mirror);
            }
            if (switched) switches++;
        }
        System.out.printf("%s mirrored=%s read mirrored=%s switched=%d/%d%n", name, mirrored, readMirrored, switches, SESSIONS);
        assertTrue(mirrored != readMirrored ? switches >= .8 * SESSIONS : switches <= .005 * SESSIONS, "switches: " + switches);
    }
}
