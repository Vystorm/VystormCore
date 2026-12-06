package Vystorm.vystorm_core.panel.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.panel.PanelOpenResult;
import Vystorm.vystorm_core.panel.PanelSpec;
import Vystorm.vystorm_core.panel.PanelTesting;
import Vystorm.vystorm_core.web.internal.clientproto.panel.Deadline;
import Vystorm.vystorm_core.web.internal.clientproto.panel.PanelDocument;
import Vystorm.vystorm_core.web.internal.clientproto.panel.PanelSchema;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

/**
 * Spectators (owner rule: every menu works in spectator mode) get no screen; a page with a situation map must then
 * open as Core's dialog with the map's text lines instead of "not available".
 */
class PanelMapDemoTest {
    static Player player() {
        World world = mock(World.class);
        when(world.getName()).thenReturn("world");
        Player p = mock(Player.class);
        when(p.getUniqueId()).thenReturn(UUID.fromString("00000000-0000-0000-0000-0000000000aa"));
        when(p.getLocation()).thenReturn(new Location(world, 10, 64, 20, 180f, 0f));
        return p;
    }

    @Test
    void givenSpectatorWithoutScreen_whenTheDemoOpens_thenItTakesTheDialogRouteWithTheMapLines() {
        PanelSpec spec = PanelMapDemo.spec();
        assertTrue(spec.dialogFallback(), "without a screen the opener must be allowed to use Core's dialog");
        JsonObject raw = PanelTesting.render(spec, player(), "");
        PanelDocument d = PanelSchema.document(raw, Deadline.NONE);
        DialogDowngrade.Plan plan = DialogDowngrade.plan(d, Map.of(), 0, false);
        assertTrue(plan.capable(), plan.reason());
        List<String> body = plan.body().stream().filter(b -> b instanceof DialogDowngrade.TextBody)
                .map(b -> ((DialogDowngrade.TextBody) b).text().plainText()).toList();
        assertTrue(body.stream().anyMatch(l -> l.contains("Beacon") && l.contains("8 m") && l.contains("east")), body.toString());
        assertTrue(body.stream().anyMatch(l -> l.contains("Test elite") && l.contains("300 m") && l.contains("south-west")), body.toString());
    }

    @Test
    void givenOpenResult_whenAScreenIsOpen_thenTheChatNamesTheScreenNotTheDialog() {
        assertEquals("screen", PanelMapDemo.route(PanelOpenResult.DIALOG, true));
        assertEquals("dialog", PanelMapDemo.route(PanelOpenResult.DIALOG, false));
        assertEquals("none", PanelMapDemo.route(PanelOpenResult.NONE, false));
    }
}
