package Vystorm.vystorm_core.panel.internal;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import Vystorm.vystorm_core.screen.ScreenWidget;
import Vystorm.vystorm_core.screen.internal.ScreenGeometry;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 0.88.2: the Features list (card, selected row, row button, badge with label, switch with track and knob) stacks more
 * than six layers. On 26.3 every layer above the sixth shared one sort distance, so the "off" label of the selected row
 * or a switch knob was drawn behind its box at random. Every display must now sort in front of everything below it.
 */
class FeatureRowsLayersTest {
    @Test void givenFeaturesLikeList_whenLayered_thenEveryWidgetSortsInFrontOfEverythingItCovers() {
        Ui.Box list = Ui.col().id("features").gap(2).scrollY(200);
        for (int i = 0; i < 3; i++) {
            Ui.Box r = Ui.row().id("row-" + i).listRow(i == 0).gap(6);
            r.child(Ui.button("pick-" + i).label("Row " + i).ghost().rowTarget().onClick(a -> Result.ok()));
            r.child(Ui.col().gap(1).grow(5).children(Ui.text("Row " + i).nowrap(), Ui.text("core · path").small().nowrap()));
            r.child(Ui.row().width(110).gap(2).child(Ui.badge("off").color("#e06c6c").solid()));
            r.child(Ui.row().width(40).justify(Ui.Justify.END).child(Ui.toggle("on-" + i, " ").asSwitch().value(i == 1).onChange((a, v) -> Result.ok())));
            list.child(r);
        }
        Panel p = Panel.page("Features").size(Panel.Size.LARGE).children(
                Ui.row().bar().gap(6).children(Ui.text("Plugin").nowrap().width(40),
                        Ui.toggle("off-only", "off only").asSwitch().value(false).onChange((a, v) -> Result.ok())),
                Ui.row().gap(8).children(Ui.col().grow(3).child(Ui.col().card().child(list)), Ui.col().gap(2).card().grow(2).child(Ui.text("detail"))));
        List<ScreenWidget> ws = ScreenLayoutBlocksTest.layout(p, new PanelScreenLayout.View()).layout().widgets();

        List<double[]> rects = new ArrayList<>();
        List<Boolean> boxed = new ArrayList<>(), bare = new ArrayList<>();
        for (ScreenWidget w : ws) {
            rects.add(new double[] { w.u(), w.v(), w.width(), w.height() });
            boxed.add(w.kind() == ScreenWidget.Kind.FILL || w.kind() == ScreenWidget.Kind.BUTTON || w.kind() == ScreenWidget.Kind.INPUT
                    || (w.restingFill() >>> 24) > 0 || w.selected());
            bare.add(w.kind() == ScreenWidget.Kind.FILL);
        }
        int[][] layers = ScreenGeometry.layers(rects, boxed, bare);
        int top = 0;
        for (int[] l : layers) top = Math.max(top, l[1]);
        assertTrue(top > 6, "the list really stacks more than the six layers of 0.66.1 (" + top + ")");
        double step = ScreenGeometry.layerStep(top);
        for (int i = 0; i < ws.size(); i++) {
            double box = ScreenGeometry.layerDistance(layers[i][0], 1, step), content = ScreenGeometry.layerDistance(layers[i][1], 1, step);
            if (boxed.get(i) && !bare.get(i)) assertTrue(content < box, ws.get(i).id() + ": its label sorts in front of its box");
            for (int j = 0; j < i; j++) {
                double[] a = rects.get(i), b = rects.get(j);
                boolean overlap = a[0] < b[0] + b[2] - 1e-9 && b[0] < a[0] + a[2] - 1e-9 && a[1] < b[1] + b[3] - 1e-9 && b[1] < a[1] + a[3] - 1e-9;
                if (overlap) assertTrue(box < ScreenGeometry.layerDistance(layers[j][1], 1, step),
                        ws.get(i).id() + " sorts in front of " + ws.get(j).id() + " below it");
            }
            assertTrue(content > 1.05, ws.get(i).id() + " stays behind the pointer");
        }
    }
}
