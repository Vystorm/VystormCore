package Vystorm.vystorm_core._uiMethods.settings;

import Vystorm.vystorm_core.lang.Localization;
import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.PanelOpenResult;
import Vystorm.vystorm_core.panel.PanelSpec;
import Vystorm.vystorm_core.panel.Panels;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import Vystorm.vystorm_core.screen.ScreenProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * The feature switches as a Core panel with the screen layout blocks (0.74.0), built like Vystorm Control's game-rule
 * page: a selector bar (plugin chips, search, counter, "off only" switch), the scrolling feature list on the left (name,
 * plugin and key under it, chips "off", "changed", "needs restart", the switch at the right edge, the chosen row
 * outlined), the chosen feature's detail card on the right and a bottom bar with the last change and the config editor.
 * A switch flips and saves exactly like before ({@link ConfigEditorService#toggleFeature}: permission check, backup,
 * history, reload hook, restart notice). Without a screen the panel's fallback is the config editor overview, as
 * before. Server thread. Core-internal.
 */
final class FeaturePanel {
    static final String NAME = "features";
    static final String ALL = "";
    static final int LIST_PX = 128;
    private static volatile boolean registered;

    private FeaturePanel() {}

    private static Vystorm.vystorm_core.lang.Lang lang() { return Localization.get().core(); }

    /** One feature switch of one plugin as the list shows it. */
    record Entry(String plugin, ConfigEditorService.PluginState state, ConfigEditorService.FeatureView feature) {
        String key() { return plugin + ":" + feature.file() + ":" + feature.path(); }
        boolean changed() { return feature.on() != feature.def(); }
        boolean restart() { return feature.activation() == SettingPolicy.Activation.RESTART; }
    }

    /** The view of one player: chosen plugin ("" = all), search, "off only", chosen feature (session values). */
    record Filter(String plugin, String search, boolean offOnly) {}

    /** Pure filter: plugin, search (label, key, plugin, description) and "off only"; keeps the plugins' order. */
    static List<Entry> filter(List<Entry> all, Filter f, java.util.function.Function<Entry, String> label, java.util.function.Function<Entry, String> description) {
        String s = f.search() == null ? "" : f.search().trim().toLowerCase(Locale.ROOT);
        List<Entry> out = new ArrayList<>();
        for (Entry e : all) {
            if (f.plugin() != null && !f.plugin().isEmpty() && !e.plugin().equalsIgnoreCase(f.plugin())) continue;
            if (f.offOnly() && e.feature().on()) continue;
            if (!s.isEmpty()) {
                String hay = (label.apply(e) + " " + e.feature().path() + " " + e.plugin() + " " + description.apply(e)).toLowerCase(Locale.ROOT);
                if (!hay.contains(s)) continue;
            }
            out.add(e);
        }
        return out;
    }

    /** The chips of a row, most important first: off, changed from the default, needs a restart. */
    static List<String> chips(Entry e) {
        List<String> out = new ArrayList<>();
        if (!e.feature().on()) out.add("off");
        if (e.changed()) out.add("changed");
        if (e.restart()) out.add("restart");
        return out;
    }

    /** The chosen entry: the remembered key when still listed, else the first row; null for an empty list. */
    static Entry selected(List<Entry> shown, String key) {
        for (Entry e : shown) if (e.key().equals(key)) return e;
        return shown.isEmpty() ? null : shown.getFirst();
    }

    static List<Entry> entries(ConfigEditorService service, Player player) {
        List<Entry> out = new ArrayList<>();
        for (ConfigEditorService.PluginState state : FeatureScreen.plugins(service, player))
            for (ConfigEditorService.FeatureView f : service.features(state)) out.add(new Entry(FeatureScreen.displayName(state.owner), state, f));
        return out;
    }

    /**
     * Opens the panel (registering it on first use). False when Core's panels are off; then the caller keeps the old
     * screen. {@code only} null = all plugins.
     */
    static boolean open(ConfigEditorService service, Player player, ConfigEditorService.PluginState only) {
        Plugin core = service.corePlugin();
        if (core == null || !Panels.enabled()) return false;
        try {
            Panels panels = Panels.of(core);
            if (!registered) {
                synchronized (FeaturePanel.class) {
                    if (!registered) {
                        panels.register(NAME, PanelSpec.builder(lang().ref("features.title"))
                                .access(p -> !FeatureScreen.plugins(service, p).isEmpty())
                                .fallback(service::showOverview)
                                .render(ctx -> render(ctx, service)).build());
                        registered = true;
                    }
                }
            }
            PanelOpenResult r = panels.open(player, NAME, only == null ? "" : FeatureScreen.displayName(only.owner));
            return r != null && r != PanelOpenResult.NONE;
        } catch (RuntimeException failure) {
            core.getLogger().warning("[Features] Feature panel not available: " + failure);
            return false;
        }
    }

    private static String plain(Player p, String key, Object... placeholders) { return lang().plain(p, key, placeholders); }

    static Panel render(PanelContext ctx, ConfigEditorService service) {
        Player p = ctx.player();
        var session = ctx.session();
        if (session.get("plugin") == null) session.put("plugin", ctx.arg() == null ? ALL : ctx.arg());
        Filter f = new Filter(session.get("plugin"), session.get("search") instanceof String s ? s : "", Boolean.TRUE.equals(session.get("offOnly")));
        List<Entry> all = entries(service, p);
        java.util.function.Function<Entry, String> label = e -> Localization.get().resolve(p, e.feature().label());
        java.util.function.Function<Entry, String> desc = e -> { String d = Localization.get().resolve(p, e.feature().description()); return d == null ? "" : d; };
        List<Entry> shown = filter(all, f, label, desc);
        Entry sel = selected(shown, session.get("selected") instanceof String k ? k : null);

        Ui.Select plugins = Ui.select("plugin", "").chips().option("all", plain(p, "features.panel.all"));
        List<String> names = new ArrayList<>();
        for (Entry e : all) if (!names.contains(e.plugin())) names.add(e.plugin());
        for (int i = 0; i < names.size(); i++) plugins.option("p" + i, names.get(i));
        int chosen = names.indexOf(f.plugin());
        plugins.value(chosen < 0 ? "all" : "p" + chosen).onChange((a, value) -> {
            int i = value.startsWith("p") ? parse(value.substring(1)) : -1;
            a.session().put("plugin", i >= 0 && i < names.size() ? names.get(i) : ALL);
            a.session().put("chips", false);
            a.refresh();
            return Result.ok();
        });
        // 0.89.0 (owner 2026-12-19): with one plugin chosen only its chip stays and the list takes the room of the others;
        // a click on that chip brings every chip back
        boolean folded = folded(chosen, session.get("chips"));
        Ui.Element<?> pick = folded
                ? Ui.button("plugin-chosen").label(names.get(chosen)).primary()
                        .onClick(a -> { a.session().put("chips", true); a.refresh(); return Result.ok(); })
                : plugins.grow(3);
        Ui.Box bar = Ui.row().bar().gap(6).children(Ui.text(plain(p, "features.panel.plugin")).style(Ui.TextStyle.MUTED).nowrap().width(40), pick);
        if (folded) bar.child(Ui.spacer(1).grow(3));   // search, counter and switch stay at the right
        bar.children(
                Ui.input("search", "").value(f.search()).placeholder(plain(p, "features.panel.search-hint")).maxLength(32).width(150)
                        .search((a, value) -> { a.session().put("search", value == null ? "" : value); a.refresh(); return Result.ok(); }),
                Ui.text(plain(p, "features.panel.count", "shown", shown.size(), "all", all.size())).style(Ui.TextStyle.MUTED).nowrap().width(52),
                Ui.toggle("off-only", plain(p, "features.panel.off-only")).asSwitch().value(f.offOnly())
                        .onChange((a, value) -> { a.session().put("offOnly", value); a.refresh(); return Result.ok(); }));

        Ui.Box list = Ui.col().id("features").gap(2).scrollY(folded ? foldedListPx(service, p) : LIST_PX);
        if (shown.isEmpty()) list.child(Ui.text(plain(p, "features.panel.none")).style(Ui.TextStyle.MUTED));
        for (int i = 0; i < shown.size(); i++) list.child(row(p, service, shown.get(i), i, sel != null && sel.key().equals(shown.get(i).key()), label));
        Ui.Box detail = Ui.col().gap(2).card();
        if (sel != null) detail(p, detail, sel, label.apply(sel), desc.apply(sel));
        else detail.child(Ui.text(plain(p, "features.panel.none")).style(Ui.TextStyle.MUTED));

        Object title = f.plugin() == null || f.plugin().isEmpty() ? lang().ref("features.title") : plain(p, "features.title-plugin", "plugin", f.plugin());
        Panel panel = Panel.page(title).subtitle(plain(p, "features.panel.crumb", "plugins", names.size(), "features", all.size()))
                .icon(Ui.item(Material.LEVER)).size(Panel.Size.LARGE)
                .children(bar, Ui.row().gap(8).children(Ui.col().grow(3).child(Ui.col().card().child(list)), detail.grow(2)));
        if (sel != null) {
            String plugin = sel.state().owner.getName();
            panel.footer(Ui.button("editor").label(plain(p, "features.panel.editor"))
                    .onClick(a -> { a.closeAndThen(pl -> service.open(pl, plugin)); return Result.ok(); }));
        }
        panel.footerNote(last(p, service));
        return panel;
    }

    /** True when one plugin is chosen and its chips were not opened again ({@code chips} = the session flag). */
    static boolean folded(int chosen, Object chips) { return chosen >= 0 && !Boolean.TRUE.equals(chips); }

    /**
     * 0.89.0: height in panel pixels of the feature list while the plugin chips are folded: what is left of the player's
     * screen panel (86 % of the view) after the header with subtitle, the one-line bar, the card padding, the footer
     * with the Config editor button and the gaps; at least 80, at most 360.
     */
    static int foldedListPx(ScreenProfile profile) {
        double units = 0.86 * profile.viewHeight() / profile.scale()   // panel height in units of scale 1
                - 0.1 - 0.034                                         // header and subtitle
                - 0.062 - 0.012                                       // bar line and its gap
                - 0.04                                                // card padding
                - 0.065 - 0.062 - 0.012                               // footer hint, footer button row, gap
                - 0.012 * 2 - 0.03;                                   // body gaps and a safety margin
        return (int) Math.max(80, Math.min(360, Math.floor(units / 0.0042)));
    }

    private static int foldedListPx(ConfigEditorService service, Player p) {
        ScreenProfile profile = ScreenProfile.DEFAULT;
        try {
            Plugin core = service.corePlugin();
            if (core != null) profile = Vystorm.vystorm_core.screen.Screens.of(core).profile(p);
        } catch (RuntimeException | LinkageError none) { /* no screens (tests, old servers): the default profile */ }
        return foldedListPx(profile == null ? ScreenProfile.DEFAULT : profile);
    }

    private static int parse(String s) { try { return Integer.parseInt(s); } catch (NumberFormatException bad) { return -1; } }

    private static Ui.Element<?> row(Player p, ConfigEditorService service, Entry e, int index, boolean selected, java.util.function.Function<Entry, String> label) {
        String key = e.key();
        Ui.Box r = Ui.row().id("row-" + index).listRow(selected).gap(6);
        r.child(Ui.button("pick-" + index).label(label.apply(e)).ghost().rowTarget()
                .onClick(a -> { a.session().put("selected", key); a.refresh(); return Result.ok(); }));
        r.child(Ui.col().gap(1).grow(5).children(Ui.text(label.apply(e)).nowrap(), Ui.text(e.plugin() + " · " + e.feature().path()).small().style(Ui.TextStyle.MUTED).nowrap()));
        List<String> chips = chips(e);
        Ui.Box chipBox = Ui.row().width(110).gap(2);
        if (chips.isEmpty()) chipBox.child(Ui.spacer(1));
        else {
            String c = chips.getFirst();
            String color = switch (c) { case "off" -> "#e06c6c"; case "changed" -> "#d9893b"; default -> "#9aa3b2"; };
            chipBox.child(Ui.badge(plain(p, "features.panel.chip-" + c)).color(color).solid());
        }
        r.child(chipBox);
        r.child(Ui.row().width(40).justify(Ui.Justify.END).child(Ui.toggle("on-" + index, " ").asSwitch().value(e.feature().on())
                .onChange((a, value) -> flip(a, service, key, value))));
        return r;
    }

    /** Flips the feature behind {@code key} when it is not already {@code value}; same save path as the old screen. */
    private static Result flip(Vystorm.vystorm_core.panel.PanelAction a, ConfigEditorService service, String key, boolean value) {
        Player p = a.player();
        a.session().put("selected", key);
        Optional<Entry> now = entries(service, p).stream().filter(x -> x.key().equals(key)).findFirst();
        if (now.isEmpty() || !now.get().state().owner.isEnabled()) return Result.error(plain(p, "common.settings-gone"));
        if (now.get().feature().on() == value) { a.refresh(); return Result.ok(); }
        String problem = service.toggleFeature(p, now.get().state(), now.get().feature());
        a.refresh();
        return problem == null ? Result.ok() : Result.error(problem);
    }

    private static void detail(Player p, Ui.Box box, Entry e, String label, String description) {
        ConfigEditorService.FeatureView f = e.feature();
        box.child(Ui.heading(label).level(2));
        box.child(Ui.text(e.plugin() + " · " + f.file() + " · " + f.path()).small().style(Ui.TextStyle.MUTED).nowrap());
        if (!description.isBlank()) box.child(Ui.text(description).maxLines(3));
        String on = plain(p, "features.state-on"), off = plain(p, "features.state-off");
        box.child(Ui.kv().row(plain(p, "features.panel.now"), f.on() ? on : off)
                .row(plain(p, "features.panel.default"), f.def() ? on : off)
                .row(plain(p, "features.panel.applies"), plain(p, e.restart() ? "features.panel.applies-restart" : "features.panel.applies-now"))
                .row(plain(p, "features.panel.plugin"), e.plugin())
                .row(plain(p, "features.panel.key"), f.file() + ": " + f.path()));
        box.child(Ui.lines(plain(p, "features.panel.command") + " /vadmin features " + e.state().owner.getName(),
                plain(p, "features.panel.file") + " plugins/" + e.state().owner.getName() + "/" + f.file() + "  " + f.path() + ": " + f.on()).code().nowrap());
    }

    /** The newest change in Core's config history that this player may see, as one line. */
    static String last(Player p, ConfigEditorService service) {
        ConfigHistory h = service.history();
        if (h != null) {
            List<String> mine = FeatureScreen.plugins(service, p).stream().map(s -> s.owner.getName()).toList();
            for (ConfigHistory.Entry e : h.newestFirst(x -> mine.stream().anyMatch(n -> n.equalsIgnoreCase(x.plugin())))) {
                if (e.changes().isEmpty()) continue;
                var c = e.changes().getFirst();
                String when = java.time.format.DateTimeFormatter.ofPattern("HH:mm").withZone(java.time.ZoneId.systemDefault()).format(java.time.Instant.ofEpochMilli(e.time()));
                return plain(p, "features.panel.last", "path", c.path(), "before", String.valueOf(c.before()), "after", String.valueOf(c.after()),
                        "plugin", e.plugin(), "actor", e.actor(), "time", when);
            }
        }
        return plain(p, "features.panel.last-none");
    }
}
