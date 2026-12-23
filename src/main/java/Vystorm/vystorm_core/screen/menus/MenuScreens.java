package Vystorm.vystorm_core.screen.menus;

import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import Vystorm.vystorm_core.picker.PlayerPick;
import Vystorm.vystorm_core.picker.PlayerSource;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.bukkit.entity.Player;

/** A command menu as a Core panel (shown as a Vystorm screen). Server thread only. */
final class MenuScreens {
    private final CommandMenuService service;

    MenuScreens(CommandMenuService service) { this.service = service; }

    /** Element ids: {@code [a-z0-9][a-z0-9_.:/-]{0,63}}, derived from the action and the value, never from a position. */
    static String id(String... parts) {
        String joined = String.join(".", parts).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_.:/-]", "_");
        if (joined.length() > 64) joined = joined.substring(0, 55) + "." + Integer.toHexString(joined.hashCode() & 0xfffffff);
        return joined;
    }

    /** Id of a value button; values that differ only in case or in other characters get their hash, so ids stay unique. */
    static String valueId(CommandAction action, String value) {
        String plain = id("v", action.id(), value);
        return plain.equals("v." + action.id() + "." + value) ? plain : id("v", action.id(), value, Integer.toHexString(value.hashCode()));
    }

    /** Option ids of a choice must match Core's row keys ({@code [A-Za-z0-9_.:-]{1,64}}): {@code #global} becomes {@code _global}. */
    static String optionId(String option) {
        String id = option.replaceAll("[^A-Za-z0-9_.:-]", "_");
        return id.length() > 64 ? id.substring(0, 64) : id;
    }

    /** The option behind an option id, or the raw value when none matches (the value check then refuses it). */
    static String option(List<String> options, String id) {
        for (String option : options) if (optionId(option).equals(id)) return option;
        return id;
    }

    /**
     * A text of this menu for the viewer: the add-on's own keys, Core's shared ones otherwise. Not {@code ctx.text},
     * which only knows the panel owner's (the add-on's) bundle.
     */
    private String text(PanelContext ctx, String key, Object... placeholders) {
        return service.lang().plain(ctx.player(), key, placeholders);
    }

    Panel render(PanelContext ctx, CommandMenu menu) {
        Player player = ctx.player();
        boolean hasPlayer = service.hasPage(player, menu, false);
        boolean hasAdmin = service.hasPage(player, menu, true);
        String stored = ctx.session().get("tab");
        boolean admin = stored != null ? stored.equals("admin") && hasAdmin : (("admin".equals(ctx.arg()) && hasAdmin) || !hasPlayer);
        Panel panel = Panel.page(text(ctx, "cmd." + menu.key() + ".title")).subtitle(text(ctx, "cmd." + menu.key() + ".desc"))
                .icon(Ui.item(menu.icon())).size(Panel.Size.LARGE);
        Ui.Box body = body(ctx, menu, service.page(player, menu, admin));
        if (hasPlayer && hasAdmin) {
            Ui.Tabs tabs = Ui.tabs("page");
            if (admin) tabs.lazyTab("player", text(ctx, "cmd.tab.player")).tab("admin", text(ctx, "cmd.tab.admin"), body);
            else tabs.tab("player", text(ctx, "cmd.tab.player"), body).lazyTab("admin", text(ctx, "cmd.tab.admin"));
            panel.child(tabs.select(admin ? "admin" : "player").onTab((a, tab) -> {
                a.session().put("tab", tab);
                a.refresh();
                return Result.ok();
            }));
        } else panel.child(body);
        return panel;
    }

    private Ui.Box body(PanelContext ctx, CommandMenu menu, MenuPage page) {
        Ui.Box body = Ui.col().gap(6);
        // the plugin's own windows first, in their own section: the button closes this menu and the plugin opens its
        // window, which the chest bridge shows as a screen where that is switched on
        Ui.Grid windows = Ui.grid(3).gap(4);
        boolean anyWindow = false;
        for (MenuPage.Block block : page.blocks()) {
            if (block instanceof MenuPage.Quick q && q.action().window()) { windows.child(quickButton(ctx, menu, q)); anyWindow = true; }
        }
        if (anyWindow) body.child(Ui.section(text(ctx, "cmd.windows", "plugin", text(ctx, "cmd." + menu.key() + ".title"))).children(windows));
        Ui.Grid quick = Ui.grid(3).gap(4);
        boolean anyQuick = false;
        for (MenuPage.Block block : page.blocks()) {
            if (block instanceof MenuPage.Quick q && !q.action().window()) { quick.child(quickButton(ctx, menu, q)); anyQuick = true; }
        }
        if (anyQuick) body.child(quick);
        for (MenuPage.Block block : page.blocks()) {
            String label = text(ctx, "cmd." + menu.key() + "." + block.action().id());
            if (block instanceof MenuPage.Entries e) {
                Ui.Grid grid = Ui.grid(3).gap(4);
                for (String value : e.values()) {
                    Ui.Button button = Ui.button(valueId(e.action(), value)).label(service.option(ctx.player(), e.action().params().get(0), value)).icon(Ui.item(e.action().icon()))
                            .onClick(a -> run(a, menu, e.action(), Map.of(e.action().params().get(0).id(), value)));
                    if (e.action().confirm()) button.confirm(label, text(ctx, "cmd.confirm", "action", label + ": " + value)).danger();
                    grid.child(button);
                }
                body.child(Ui.section(label).children(grid));
            } else if (block instanceof MenuPage.Form f) {
                // one label only: a field named like its section ("Home" over "Home") stands in a plain card instead
                boolean repeated = false;
                for (CommandAction.Param param : f.action().params()) repeated |= MenuPage.repeats(label, text(ctx, "cmd.param." + param.id()));
                if (repeated) body.child(Ui.col().card().children(form(ctx, menu, f, label)));
                else body.child(Ui.section(label).children(form(ctx, menu, f, label)));
            }
        }
        if (page.blocks().isEmpty()) body.child(Ui.text(text(ctx, "cmd.empty")));
        return body;
    }

    private Ui.Button quickButton(PanelContext ctx, CommandMenu menu, MenuPage.Quick q) {
        CommandAction action = q.action();
        String label = text(ctx, "cmd." + menu.key() + "." + action.id());
        Ui.Button button = Ui.button(id("a", action.id())).label(label).icon(Ui.item(action.icon()));
        if (q.pickPlayer()) {
            String param = action.params().get(0).id();
            return button.onClick(a -> pickPlayer(a, menu, action, param));
        }
        if (action.confirm()) button.confirm(label, text(ctx, "cmd.confirm", "action", label)).danger();
        return button.onClick(a -> run(a, menu, action, Map.of()));
    }

    private Ui.Form form(PanelContext ctx, CommandMenu menu, MenuPage.Form f, String label) {
        CommandAction action = f.action();
        Ui.Form form = Ui.form(id("f", action.id()), text(ctx, "cmd.run"));
        for (CommandAction.Param param : action.params()) {
            String fieldId = id("f", action.id(), param.id());
            Object fieldLabel = text(ctx, "cmd.param." + param.id()) + (param.optional() ? " " + text(ctx, "cmd.optional") : "");
            Optional<List<String>> options = f.options().getOrDefault(param.id(), Optional.empty());
            if (options.isPresent() && !options.get().isEmpty()) {
                Ui.Select select = Ui.select(fieldId, fieldLabel);
                for (String option : options.get()) select.option(optionId(option), service.option(ctx.player(), param, option));
                select.value(optionId(options.get().get(0)));
                if (options.get().size() > 6) select.searchable();
                form.child(select);
            } else {
                Ui.Input input = Ui.input(fieldId, fieldLabel).maxLength(param.kind() == CommandAction.Param.Kind.NODE ? 128 : 48);
                if (param.kind() == CommandAction.Param.Kind.PLAYER) input.placeholder(text(ctx, "cmd.placeholder.player"));
                form.child(input);
            }
        }
        if (action.confirm()) form.confirm(label, text(ctx, "cmd.confirm", "action", label));
        return form.onSubmit((a, fields) -> {
            Map<String, String> values = new HashMap<>();
            for (CommandAction.Param param : action.params()) {
                Object raw = fields.get(id("f", action.id(), param.id()));
                if (raw == null) continue;
                Optional<List<String>> options = f.options().getOrDefault(param.id(), Optional.empty());
                String value = raw.toString().trim();
                values.put(param.id(), options.isPresent() && !options.get().isEmpty() ? option(options.get(), value) : value);
            }
            return run(a, menu, action, values);
        });
    }

    private Result run(PanelAction a, CommandMenu menu, CommandAction action, Map<String, String> values) {
        Player player = a.player();
        if (!service.available(menu)) return Result.error(service.lang().plain(player, "cmd.unavailable", "plugin", menu.plugin()));
        if (!service.visible(player, action)) return Result.error(service.lang().plain(player, "no-permission"));
        if (menu.lines(action, values, true).isEmpty()) return Result.error(service.lang().plain(player, "cmd.invalid"));
        a.closeAndThen(p -> service.sendOrTell(p, menu, action, values));
        return Result.ok();
    }

    private Result pickPlayer(PanelAction a, CommandMenu menu, CommandAction action, String param) {
        var pickers = service.core().gui().pickers();
        if (!pickers.available()) return Result.error(service.lang().plain(a.player(), "cmd.picker-off"));
        PlayerPick pick = PlayerPick.builder(service.lang().ref("cmd." + menu.key() + "." + action.id()))
                .subtitle(service.lang().ref("cmd.pick-player"))
                .sources(PlayerSource.ONLINE, PlayerSource.NEARBY, PlayerSource.RECENT, PlayerSource.SEARCH)
                .includeSelf(false).single()
                .onPick((viewer, picks) -> {
                    if (picks.chosen().isEmpty()) return Result.ok();
                    String name = picks.chosen().get(0).name();
                    Optional<String> error = service.send(viewer, menu, action, Map.of(param, name));
                    return error.map(key -> Result.error(service.lang().plain(viewer, key, "plugin", menu.plugin()))).orElseGet(Result::ok);
                }).build();
        return pickers.players(a, pick);
    }
}
