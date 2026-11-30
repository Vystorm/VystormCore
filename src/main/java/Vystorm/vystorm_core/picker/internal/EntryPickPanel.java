package Vystorm.vystorm_core.picker.internal;

import Vystorm.vystorm_core.compat.registry.RegistryEntry;
import Vystorm.vystorm_core.compat.registry.RegistryKind;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import Vystorm.vystorm_core.picker.PickEnd;
import java.util.List;
import java.util.Locale;
import org.bukkit.entity.Player;

/**
 * The item and registry picker as a panel (0.74.0): a bar with the search (English name or id) and "n of m", the tabs
 * as chips, the entries (items as a 9-wide icon grid, other registries as list rows with the name in the player's
 * language and the id under it), paging, and a detail card with the chosen entry, its value (amount, level, duration)
 * and the favourite star; footer Back and Choose. Every handler checks that the flow is still the one the panel was
 * opened for. Core-internal.
 */
final class EntryPickPanel {
    static final String SEARCH = "search";

    private EntryPickPanel() {}

    static Panel render(EntryPickRuntime rt, PanelContext ctx) {
        Player viewer = ctx.player();
        Lang lang = PickerRuntime.lang();
        EntryPickFlow flow = rt.flow(viewer);
        if (flow == null || flow.ended || !flow.token.equals(ctx.arg()))
            return Panel.page(lang.component(viewer, "pickers.entry.title")).children(Ui.text(lang.component(viewer, "pickers.entry.closed")));
        return build(flow, viewer, new Handlers(rt, flow));
    }

    /** What the controls do; separate so tests can render without a running server. */
    record Handlers(EntryPickRuntime rt, EntryPickFlow flow) {
        Result search(PanelAction a, String text) { return live(a, () -> flow.model.query(text)); }
        Result tab(PanelAction a, String tab) {
            return live(a, () -> {
                try { flow.model.tab(EntryPickModel.Tab.valueOf(tab.toUpperCase(Locale.ROOT))); } catch (IllegalArgumentException unknown) { }
            });
        }
        Result page(PanelAction a, int delta) { return live(a, () -> flow.model.page(flow.model.page() + delta, pageSize(flow.model))); }
        Result choose(PanelAction a, String key) {
            if (!alive()) return gone(a);
            if (rt != null) rt.touch(flow);
            if (!flow.model.choose(key)) { a.refresh(); return Result.error(PickerRuntime.lang().plain(flow.viewer, "pickers.entry.gone")); }
            if (rt != null && !flow.model.needsValue()) return done(a);   // nothing to set (a block picker): the click is the choice
            a.refresh();
            return Result.ok();
        }
        Result amount(PanelAction a, double v) { return live(a, () -> flow.model.amount((int) Math.round(v))); }
        Result level(PanelAction a, double v) { return live(a, () -> flow.model.level((int) Math.round(v))); }
        Result duration(PanelAction a, String v) {
            return live(a, () -> { try { flow.model.seconds(Integer.parseInt(v.replace("d", "").replace("m", "-"))); } catch (NumberFormatException bad) { } });
        }
        Result favourite(PanelAction a) {
            return live(a, () -> {
                EntryPickModel.Choice c = flow.model.chosen();
                if (c != null && c.heldIndex() < 0) flow.model.toggleFavourite(c.entry().id());
                if (rt != null) rt.save(flow);
            });
        }
        Result done(PanelAction a) {
            if (!alive()) return gone(a);
            rt.touch(flow);
            Result r = rt.finish(flow);
            if (!flow.ended) { a.refresh(); return r; }
            if (rt.flow(flow.viewer) != null || rt.rt.flow(flow.viewer) != null) return Result.ok();   // onPick opened the next picker
            a.closeAndThen(p -> rt.returnLater(flow, r));
            return Result.ok();
        }
        Result back(PanelAction a) {
            if (!alive()) return gone(a);
            rt.end(flow, PickEnd.BACK, false);
            a.closeAndThen(p -> rt.returnLater(flow, null));
            return Result.ok();
        }

        private Result live(PanelAction a, Runnable change) {
            if (!alive()) return gone(a);
            if (rt != null) rt.touch(flow);
            change.run();
            a.refresh();
            return Result.ok();
        }

        private boolean alive() { return !flow.ended && (rt == null || rt.flow(flow.viewer) == flow); }

        private Result gone(PanelAction a) {
            a.closeAndThen(p -> { });
            return Result.error(PickerRuntime.lang().plain(flow.viewer, "pickers.entry.closed"));
        }
    }

    static int pageSize(EntryPickModel m) { return m.kind() == RegistryKind.ITEM ? EntryPickModel.SCREEN_PAGE : EntryPickModel.LIST_PAGE; }

    /** {@code 10 s}, {@code 5 min}, {@code infinite}. */
    static Object durationLabel(Lang lang, Player viewer, int seconds) {
        if (seconds < 0) return lang.component(viewer, "pickers.entry.infinite");
        if (seconds < 60) return lang.component(viewer, "pickers.entry.seconds", "s", seconds);
        return lang.component(viewer, "pickers.entry.minutes", "m", seconds / 60);
    }

    /** A line that the client translates (the English name is the fallback and what other routes show). */
    static Ui.Text name(RegistryEntry e) {
        Ui.Text t = Ui.text(e.name());
        if (e.translationKey() != null && e.translationKey().matches("[a-z0-9_.\\-]{1,128}")) t.translate(e.translationKey());
        return t;
    }

    static Panel build(EntryPickFlow flow, Player viewer, Handlers h) {
        Lang lang = PickerRuntime.lang();
        EntryPickModel m = flow.model;
        boolean items = m.kind() == RegistryKind.ITEM;
        Panel panel = Panel.page(PickerRuntime.component(viewer, flow.pick.title())).size(Panel.Size.LARGE)
                .subtitle(flow.pick.subtitle() != null ? PickerRuntime.component(viewer, flow.pick.subtitle()) : lang.component(viewer, "pickers.entry.search-hint"));
        List<EntryPickModel.Choice> shown = m.shown();

        // top bar: search, counter, tabs
        Ui.Input search = Ui.input(SEARCH, lang.component(viewer, "pickers.entry.search-label")).inline().value(m.query()).maxLength(48)
                .placeholder(lang.component(viewer, "pickers.entry.search-placeholder")).search((a, text) -> h.search(a, text)).grow(3);
        Ui.Text counter = Ui.text(lang.component(viewer, "pickers.entry.counter", "shown", shown.size(), "total", m.tab() == EntryPickModel.Tab.INVENTORY ? m.held().size() : m.total()))
                .style(Ui.TextStyle.MUTED).nowrap();
        panel.child(Ui.row().bar().gap(8).children(search, counter));
        Ui.Select tabs = Ui.select("tab", " ").chips().value(m.tab().name().toLowerCase(Locale.ROOT)).onChange((a, v) -> h.tab(a, v));
        for (EntryPickModel.Tab t : m.tabs()) {
            String id = t.name().toLowerCase(Locale.ROOT);
            Object label = switch (t) {
                case RECENT -> lang.component(viewer, "pickers.entry.tab.recent", "count", m.recent().size());
                case FAVOURITES -> lang.component(viewer, "pickers.entry.tab.favourites", "count", m.favourites().size());
                default -> lang.component(viewer, "pickers.entry.tab." + id);
            };
            tabs.option(id, label);
        }
        panel.child(tabs);

        // entries
        int per = pageSize(m);
        m.page(m.page(), per);
        List<EntryPickModel.Choice> page = m.pageOf(per);
        String chosenKey = m.chosen() == null ? null : m.chosen().key();
        Ui.Box left = Ui.col().gap(4).grow(3);
        if (page.isEmpty()) {
            String empty = switch (m.tab()) { case RECENT -> "empty-recent"; case FAVOURITES -> "empty-favourites"; default -> "empty"; };
            left.child(Ui.text(lang.component(viewer, "pickers.entry." + empty)).style(Ui.TextStyle.MUTED));
        } else if (items) {
            Ui.Grid grid = Ui.grid(9).gap(2);
            for (int i = 0; i < page.size(); i++) {
                EntryPickModel.Choice c = page.get(i);
                Ui.ItemIcon icon = Ui.item(c.entry().icon(), null).id("e-" + i).tooltip(c.entry().name(), c.entry().id());
                if (c.key().equals(chosenKey)) icon.slot();
                if (c.heldIndex() >= 0 && c.heldIndex() < flow.heldStacks.size() && flow.heldStacks.get(c.heldIndex()).getEnchantments().size() > 0) icon.glint();
                String key = c.key();
                grid.child(icon.onClick(a -> h.choose(a, key)));
            }
            left.child(grid);
        } else {
            Ui.Box list = Ui.col().gap(2);
            for (int i = 0; i < page.size(); i++) {
                EntryPickModel.Choice c = page.get(i);
                String key = c.key();
                list.child(Ui.row().id("r-" + i).listRow(key.equals(chosenKey)).children(
                        Ui.button("e-" + i).label(c.entry().name()).rowTarget().onClick(a -> h.choose(a, key)),
                        Ui.item(c.entry().icon(), null),
                        Ui.col().gap(1).grow(1).children(name(c.entry()), Ui.text(c.entry().id()).small().style(Ui.TextStyle.MUTED))));
            }
            left.child(list);
        }
        int pages = m.pages(per);
        if (pages > 1) {
            left.child(Ui.row().gap(4).justify(Ui.Justify.CENTER).children(
                    Ui.button("prev").label("◀").disabled(m.page() == 0).onClick(a -> h.page(a, -1)),
                    Ui.text(lang.component(viewer, "pickers.entry.page", "page", m.page() + 1, "pages", pages)).style(Ui.TextStyle.MUTED).nowrap(),
                    Ui.button("next").label("▶").disabled(m.page() >= pages - 1).onClick(a -> h.page(a, 1))));
        }

        // detail card
        Ui.Box card = Ui.col().card().gap(4).grow(2);
        EntryPickModel.Choice c = m.chosen();
        if (c == null) {
            card.child(Ui.text(lang.component(viewer, "pickers.entry.none-chosen")).style(Ui.TextStyle.MUTED));
        } else {
            RegistryEntry e = c.entry();
            card.child(Ui.row().gap(8).children(Ui.item(e.icon(), null).size(32).screenSize(48),
                    Ui.col().gap(1).grow(1).children(name(e), Ui.text(e.id()).small().style(Ui.TextStyle.MUTED))));
            if (c.heldIndex() >= 0) card.child(Ui.text(lang.component(viewer, "pickers.entry.from-inventory")).small().style(Ui.TextStyle.MUTED));
            if (m.amountField())
                card.child(Ui.row().gap(8).children(Ui.text(lang.component(viewer, "pickers.entry.amount")).grow(1),
                        Ui.number("amount", " ").compact().range(1, m.maxAmount(), 1).value(m.amount()).onChange((a, v) -> h.amount(a, v))));
            if (m.levelField())
                card.children(Ui.row().gap(8).children(Ui.text(lang.component(viewer, "pickers.entry.level")).grow(1),
                        Ui.number("level", " ").compact().range(1, m.maxLevel(), 1).value(m.level()).onChange((a, v) -> h.level(a, v))),
                        Ui.text(lang.component(viewer, "pickers.entry.level-max", "max", m.maxLevel())).small().style(Ui.TextStyle.MUTED));
            if (m.hasDuration()) {
                Ui.Select dur = Ui.select("duration", lang.component(viewer, "pickers.entry.duration")).inlineChips()
                        .value(durationId(m.seconds())).onChange((a, v) -> h.duration(a, v));
                for (int s : EntryPickModel.DURATIONS) dur.option(durationId(s), durationLabel(lang, viewer, s));
                card.child(dur);
            }
            if (c.heldIndex() < 0)
                card.child(Ui.button("favourite").label(lang.component(viewer, m.favourite(e.id()) ? "pickers.entry.favourite-remove" : "pickers.entry.favourite-add"))
                        .ghost().onClick(h::favourite));
        }
        if (flow.error != null) card.child(Ui.text(PickerRuntime.component(viewer, flow.error)).style(Ui.TextStyle.ERROR));
        panel.child(Ui.row().gap(8).children(left, card));

        Ui.Button back = Ui.button("back").label(lang.component(viewer, "pickers.entry.back")).ghost().onClick(h::back);
        Object chooseLabel = m.amountField() && c != null ? lang.component(viewer, "pickers.entry.choose-amount", "amount", m.amount())
                : lang.component(viewer, "pickers.entry.choose");
        Ui.Button done = Ui.button("done").label(chooseLabel).primary().disabled(c == null).onClick(h::done);
        panel.footer(back, done);
        return panel;
    }

    /** Select ids of the duration presets: {@code d30}, {@code dm1} for infinite. */
    static String durationId(int seconds) { return seconds < 0 ? "dm1" : "d" + seconds; }
}
