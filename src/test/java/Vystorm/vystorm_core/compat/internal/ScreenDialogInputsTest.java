package Vystorm.vystorm_core.compat.internal;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.compat.dialog.DialogBody;
import Vystorm.vystorm_core.compat.dialog.DialogButton;
import Vystorm.vystorm_core.compat.dialog.DialogInput;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import Vystorm.vystorm_core.compat.dialog.SingleOptionDialogInput;
import Vystorm.vystorm_core.screen.ScreenProfile;
import Vystorm.vystorm_core.screen.internal.ScreenRuntime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;

class ScreenDialogInputsTest {
    @Test void givenUltrawideWindow_whenWakeChoicesUseLargeControls_thenEveryRowFitsTheView() {
        double aspect = 3840.0 / 1009;
        var button = new DialogButton(Component.text("Wake"), (p, r) -> {});
        var body = DialogBody.plainMessage(Component.text("Wake up\nChoose a time"));
        var dialog = new DialogRequest(Component.text("Sleep"), List.of(body),
                List.of(DialogInput.bool("remember", Component.text("Remember")).build(),
                        DialogInput.text("hour", Component.text("Time")).build()),
                Collections.nCopies(7, button), p -> true, () -> {}, "Close", 2);
        for (var profile : List.of(new ScreenProfile(aspect, 70, 1), new ScreenProfile(aspect, 30, 1.6))) {
            var layout = ScreenDialogs.layout(profile, null, dialog, ScreenDialogs.initialValues(dialog));
            assertTrue(layout.width() + ScreenRuntime.PANEL_BORDER <= profile.viewWidth());
            assertTrue(layout.height() + ScreenRuntime.PANEL_BORDER <= profile.viewHeight());
            assertEquals(7, layout.widgets().stream().filter(w -> w.id().matches("b[0-9]+")).count());
            for (var widget : layout.widgets()) {
                assertTrue(widget.u() >= 0 && widget.u() + widget.width() <= layout.width() + 1e-9, widget.id());
                assertTrue(widget.v() >= 0 && widget.v() + widget.height() <= layout.height() + 1e-9, widget.id());
            }
        }
    }

    private static DialogRequest request(DialogInput... inputs) {
        return new DialogRequest(Component.text("Pay"), List.of(), List.of(inputs), List.of(), p -> true, () -> { });
    }

    @Test void givenInputs_whenReadingStartValues_thenEachKindGetsItsType() {
        var options = List.of(SingleOptionDialogInput.OptionEntry.create("a", Component.text("A"), false),
                SingleOptionDialogInput.OptionEntry.create("b", Component.text("B"), true));
        Map<String, Object> values = ScreenDialogs.initialValues(request(
                DialogInput.text("name", Component.text("Name")).initial("Steve").build(),
                DialogInput.text("note", Component.text("Note")).build(),
                DialogInput.bool("public", Component.text("Public")).initial(true).build(),
                DialogInput.numberRange("amount", Component.text("Amount"), 1, 64).initial(200f).build(),
                DialogInput.singleOption("mode", Component.text("Mode"), options).build()));
        assertEquals("Steve", values.get("name"));
        assertEquals("", values.get("note"));
        assertEquals(Boolean.TRUE, values.get("public"));
        assertEquals(64f, values.get("amount"), "start value is kept inside the range");
        assertEquals("b", values.get("mode"), "the entry marked initial");
        assertEquals(List.of("name", "note", "public", "amount", "mode"), List.copyOf(values.keySet()), "field order");
    }

    @Test void givenRanges_whenStepping_thenStepAndLimitsFit() {
        DialogInput whole = DialogInput.numberRange("n", Component.text("N"), 0, 100).build();
        DialogInput small = DialogInput.numberRange("n", Component.text("N"), 0, 1).build();
        DialogInput own = DialogInput.numberRange("n", Component.text("N"), 0, 100).step(2.5f).build();
        assertEquals(5f, ScreenDialogs.step(whole));
        assertEquals(0.05f, ScreenDialogs.step(small), 1e-6);
        assertEquals(2.5f, ScreenDialogs.step(own));
        assertEquals(100f, ScreenDialogs.clamp(whole, 140));
        assertEquals(0f, ScreenDialogs.clamp(whole, -3));
    }

    @Test void givenNumbers_whenShown_thenWholeOnesHaveNoDecimals() {
        assertEquals("12", ScreenDialogs.number(12f));
        assertEquals("0.25", ScreenDialogs.number(0.25f));
        assertEquals("-3", ScreenDialogs.number(-3f));
    }
}
