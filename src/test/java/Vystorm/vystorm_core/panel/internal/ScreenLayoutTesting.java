package Vystorm.vystorm_core.panel.internal;

import Vystorm.vystorm_core.screen.ScreenWidget;
import Vystorm.vystorm_core.web.internal.clientproto.panel.Deadline;
import Vystorm.vystorm_core.web.internal.clientproto.panel.PanelDocument;
import Vystorm.vystorm_core.web.internal.clientproto.panel.PanelSchema;
import com.google.gson.JsonObject;
import java.util.List;

/** Test helper for other packages: a written panel document through the shared schema and the screen layout. */
public final class ScreenLayoutTesting {
    private ScreenLayoutTesting() { }

    /** The screen widgets of a written document (large view, scale 1); throws when the schema refuses it. */
    public static List<ScreenWidget> widgets(JsonObject raw) {
        PanelDocument d = PanelSchema.document(raw, Deadline.NONE);
        return PanelScreenLayout.layout(d, new PanelScreenLayout.View(), PanelScreenLayout.metrics(d.root(), 2.49, 1.4, 1.0), PanelBlocksTest.TEXTS, List.of(),
                PanelScreenLayout.listIds(raw), PanelScreenLayout.hints(raw)).layout().widgets();
    }

    /** The plain text of a widget. */
    public static String text(ScreenWidget w) { return ScreenLayoutBlocksTest.text(w); }
}
