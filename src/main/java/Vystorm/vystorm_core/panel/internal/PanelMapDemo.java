package Vystorm.vystorm_core.panel.internal;

import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.lang.Localization;
import Vystorm.vystorm_core.panel.MapMarker;
import Vystorm.vystorm_core.panel.MapView;
import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.PanelOpenResult;
import Vystorm.vystorm_core.panel.PanelSpec;
import Vystorm.vystorm_core.panel.Panels;
import Vystorm.vystorm_core.panel.Ui;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * {@code /screen demo panelmap} (0.76.0, capability {@code panel-map}): a panel with a 2 x 2 situation map around the
 * player, the facing arrow and three fake markers placed where the demo was opened (a red "boss" 40 blocks
 * north-east, a gold "elite" 300 blocks south-west, so it sits at the edge as an arrow, and a blue "beacon" 8 blocks
 * east). The page refreshes every second for 60 seconds, so walking moves the map and the distances. Nothing in the
 * world changes. Admins only. Core-internal.
 */
public final class PanelMapDemo {
    static final String PANEL = "panelmap-demo";
    static final String PERMISSION = "vystorm_core.admin";
    static final int SECONDS = 60;

    /** Where each viewer opened the demo (the markers stay there). */
    private static final Map<UUID, Location> ORIGIN = new ConcurrentHashMap<>();
    private static final Map<UUID, BukkitTask> TICKERS = new ConcurrentHashMap<>();
    private static volatile boolean registered;

    private PanelMapDemo() {}

    static Lang lang() { return Localization.get().core(); }

    /** Opens the demo by the normal panel route (screen, client mod, dialog or chest show the map's text lines). */
    public static void open(Plugin core, Player player) {
        Panels panels = Panels.of(core);
        if (!registered) {
            panels.register(PANEL, spec());
            registered = true;
        }
        ORIGIN.put(player.getUniqueId(), player.getLocation().clone());
        PanelOpenResult result = panels.open(player, PANEL);
        boolean screen = Vystorm.vystorm_core.screen.internal.ScreenRuntime.get().session(player)
                .filter(Vystorm.vystorm_core.screen.ScreenSession::isOpen).isPresent();
        lang().send(player, "screen.demo.panelmap.opened", "route", route(result, screen), "seconds", SECONDS);
        BukkitTask old = TICKERS.remove(player.getUniqueId());
        if (old != null) old.cancel();
        int[] left = { SECONDS };
        UUID id = player.getUniqueId();
        TICKERS.put(id, Vystorm.vystorm_core.schedule.TaskGroup.of(core, "panel-demo").entityTimer(player, 20L, 20L, () -> {
            if (--left[0] < 0 || !player.isOnline()) {
                BukkitTask self = TICKERS.remove(id);
                if (self != null) self.cancel();
                ORIGIN.remove(id);
                return;
            }
            panels.refresh(player, PANEL);
        }));
    }

    /**
     * The demo's panel. {@code dialogFallback}: spectators (and anyone without a screen) get Core's dialog with the
     * map's text lines; without it the opener had no route and answered "not available".
     */
    static PanelSpec spec() {
        return PanelSpec.builder(lang().ref("screen.demo.panelmap.title"))
                .access(p -> p.hasPermission(PERMISSION))
                .render(PanelMapDemo::render)
                .dialogFallback(true)
                .build();
    }

    /** The route named in chat: the opener reports a screen as {@code DIALOG}, so an open screen is named as such. */
    static String route(PanelOpenResult result, boolean screenOpen) {
        if (result == PanelOpenResult.DIALOG && screenOpen) return "screen";
        return result.name().toLowerCase(java.util.Locale.ROOT);
    }

    static Panel render(PanelContext ctx) {
        Player player = ctx.player();
        Location here = player.getLocation();
        Location origin = ORIGIN.getOrDefault(player.getUniqueId(), here);
        MapView view = MapView.around(here).scale(1)
                .marker(MapMarker.of(origin.getX() + 28, origin.getZ() - 28, MapMarker.Shape.DOT, MapMarker.RED, lang().ref("screen.demo.panelmap.boss")))
                .marker(MapMarker.of(origin.getX() - 212, origin.getZ() + 212, MapMarker.Shape.DIAMOND, MapMarker.GOLD, lang().ref("screen.demo.panelmap.elite")))
                .marker(MapMarker.of(origin.getX() + 8, origin.getZ(), MapMarker.Shape.SQUARE, MapMarker.BLUE, lang().ref("screen.demo.panelmap.beacon")))
                .build();
        return Panel.page(lang().ref("screen.demo.panelmap.title")).size(Panel.Size.LARGE)
                .children(Ui.row().gap(8).children(
                        Ui.map("map", view).tiles(2, 2),
                        Ui.col().grow(1).children(
                                Ui.heading(lang().ref("screen.demo.panelmap.heading")).level(3),
                                Ui.text(lang().ref("screen.demo.panelmap.text")).style(Ui.TextStyle.MUTED))));
    }
}
