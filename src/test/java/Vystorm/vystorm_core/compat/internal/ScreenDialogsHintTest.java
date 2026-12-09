package Vystorm.vystorm_core.compat.internal;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.compat.dialog.DialogBody;
import Vystorm.vystorm_core.compat.dialog.DialogButton;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import Vystorm.vystorm_core.screen.ScreenLayout;
import Vystorm.vystorm_core.screen.ScreenProfile;
import Vystorm.vystorm_core.screen.ScreenWidget;
import Vystorm.vystorm_core.screen.internal.ScreenRuntime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

/** 0.84.0: dialog screens show button tooltips in a reserved hint area under the buttons (setup Features step). */
class ScreenDialogsHintTest {
    static final String CART = "Blocks that do things to carts: ice slides, steering, slime jumps, bounces and track shifts, magma spins, scaffolding elevators, lava boats and redstone lamp signals.";

    static DialogRequest features() {
        List<DialogButton> buttons = new ArrayList<>();
        buttons.add(new DialogButton(Component.text("☐ Speed blocks"), Component.text("The block under the rail sets a cart's top speed."), (p, r) -> {}));
        buttons.add(new DialogButton(Component.text("☐ Cart blocks"), Component.text(CART), (p, r) -> {}));
        for (int i = 0; i < 5; i++) buttons.add(new DialogButton(Component.text("☐ Group " + i), Component.text("Group " + i + " does things."), (p, r) -> {}));
        buttons.add(new DialogButton(Component.text("Next"), (p, r) -> {}));
        buttons.add(new DialogButton(Component.text("Back"), (p, r) -> {}));
        return new DialogRequest(Component.text("Vystorm Rails: gameplay features"), List.of(DialogBody.plainMessage(Component.text("Click a feature to switch it on or off, then continue."))),
                List.of(), buttons, p -> true, () -> {}, "Close", 1);
    }
    static String text(ScreenWidget w) { return PlainTextComponentSerializer.plainText().serialize((Component) w.text()); }
    static List<String> hintTexts(ScreenLayout layout) {
        return layout.widgets().stream().filter(w -> w.id().matches("h[0-9]")).map(ScreenDialogsHintTest::text).toList();
    }

    @Test void givenTooltipsWhenNothingIsHoveredThenTheHintAreaShowsTheIdleLine() {
        var layout = ScreenDialogs.layout(new ScreenProfile(16.0 / 9, 70, 1), null, features(), Map.of(), null);
        assertTrue(layout.widgets().stream().anyMatch(w -> w.id().equals("hline")));
        List<String> hint = hintTexts(layout);
        assertFalse(hint.isEmpty());
        assertFalse(String.join(" ", hint).isBlank());
    }

    @Test void givenALongTooltipWhenHoveredThenItIsWrappedUnderTheButtonsWithoutChangingTheFrame() {
        var profile = new ScreenProfile(16.0 / 9, 70, 1);
        var idle = ScreenDialogs.layout(profile, null, features(), Map.of(), null);
        var hovered = ScreenDialogs.layout(profile, null, features(), Map.of(), CART);
        assertEquals(idle.width(), hovered.width(), 1e-9);
        assertEquals(idle.height(), hovered.height(), 1e-9, "hovering never resizes the screen");
        List<String> lines = hintTexts(hovered);
        assertTrue(lines.size() >= 2 && lines.size() <= ScreenDialogs.HINT_LINES, lines.toString());
        assertEquals(CART, String.join(" ", lines));
        double lastButton = hovered.widgets().stream().filter(w -> w.id().matches("b[0-9]+")).mapToDouble(w -> w.v() + w.height()).max().orElseThrow();
        for (var w : hovered.widgets()) {
            if (w.id().matches("h[0-9]")) assertTrue(w.v() >= lastButton, "hint lines sit under the buttons");
            assertTrue(w.v() + w.height() <= hovered.height() + 1e-9, w.id());
        }
        assertTrue(hovered.height() + ScreenRuntime.PANEL_BORDER <= profile.viewHeight());
    }

    @Test void givenATooLongTooltipWhenShownThenItIsCutToTheReservedLines() {
        String huge = (CART + " ").repeat(6).strip();
        List<String> lines = ScreenDialogs.hintLines(huge, 1.84, 0.04);
        assertEquals(ScreenDialogs.HINT_LINES, lines.size());
        assertTrue(lines.getLast().endsWith("…"));
    }

    @Test void givenNoTooltipsWhenLaidOutThenTheLayoutIsUnchanged() {
        var plain = new DialogRequest(Component.text("Sleep"), List.of(DialogBody.plainMessage(Component.text("Choose"))), List.of(),
                List.of(new DialogButton(Component.text("A"), (p, r) -> {}), new DialogButton(Component.text("B"), (p, r) -> {})), p -> true, () -> {}, "Close", 2);
        var profile = new ScreenProfile(16.0 / 9, 70, 1);
        var before = ScreenDialogs.layout(profile, null, plain, Map.of());
        var hinted = ScreenDialogs.layout(profile, null, plain, Map.of(), "ignored");
        assertEquals(before.height(), hinted.height(), 1e-9);
        assertTrue(hinted.widgets().stream().noneMatch(w -> w.id().startsWith("h")), "no hint area");
        assertFalse(ScreenDialogs.hasTooltips(plain));
    }

    @Test void givenHoverIdsWhenLookingUpTooltipsThenOnlyButtonsWithOneAnswer() {
        var request = features();
        assertEquals(CART, ScreenDialogs.hoveredTooltip(request, "b1", null));
        assertNull(ScreenDialogs.hoveredTooltip(request, "b7", null), "Next has no tooltip");
        assertNull(ScreenDialogs.hoveredTooltip(request, "close", null));
        assertNull(ScreenDialogs.hoveredTooltip(request, "b99", null));
        assertNull(ScreenDialogs.hoveredTooltip(request, null, null));
    }
}
