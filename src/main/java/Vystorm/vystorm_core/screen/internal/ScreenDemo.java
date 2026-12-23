package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core.commands.Arg;
import Vystorm.vystorm_core.commands.CommandSpec;
import Vystorm.vystorm_core.commands.CoreCommands;
import Vystorm.vystorm_core.compat.dialog.DialogButton;
import Vystorm.vystorm_core.compat.dialog.DialogInput;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.lang.Localization;
import Vystorm.vystorm_core.screen.ScreenInput;
import Vystorm.vystorm_core.screen.ScreenLayout;
import Vystorm.vystorm_core.screen.ScreenOpenResult;
import Vystorm.vystorm_core.screen.ScreenSession;
import Vystorm.vystorm_core.screen.ScreenSpec;
import Vystorm.vystorm_core.screen.ScreenWidget;
import Vystorm.vystorm_core.screen.Screens;
import java.util.List;
import java.util.Locale;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * {@code /screen} (since 0.57.0): {@code close} for everyone, {@code demo [pinned|floating|map]} for admins. The demo is the
 * calibration prototype: a title, three buttons, one text input via dialog and a counter. {@code demo map} (0.59.0)
 * opens {@link ScreenMapDemo}; {@code demo panelmap} (0.76.0) the situation map panel ({@code panel.internal.PanelMapDemo}).
 */
public final class ScreenDemo {
    private final Plugin core;
    private final Lang lang;
    private final Screens screens;

    private ScreenDemo(Plugin core) {
        this.core = core;
        this.lang = Localization.get().core();
        this.screens = Screens.of(core);
    }

    public static void register(Plugin core) {
        ScreenDemo demo = new ScreenDemo(core);
        CoreCommands.register(core, demo.lang, CommandSpec.command("screen")
                .sub("close", s -> s.playerOnly().executes(c -> demo.close(c.player())))
                .sub("settings", s -> s.playerOnly().arg(Arg.greedy("resolution").optional())
                        .executes(c -> demo.settings(c.player(), c.get("resolution"))))
                .sub("classic", s -> s.playerOnly().arg(Arg.word("state").optional())
                        .executes(c -> demo.classic(c.player(), c.get("state"))))
                // 0.88.2 (owner, T-783): players see "shader": auto | standard (normal) | shader (shader-pack mode, inverted)
                .sub("shader", s -> s.playerOnly()
                        .arg(Arg.word("mode").suggests(java.util.List.of("auto", "standard", "shader")).optional())
                        .executes(c -> demo.pointer(c.player(), c.get("mode"), true)))
                // the 0.88.1 command, hidden: its words keep their old meanings ("shader" = normal)
                .sub("pointer", s -> s.aliases("zeiger", "指针").playerOnly().hidden().arg(Arg.word("mode").optional())
                        .executes(c -> demo.pointer(c.player(), c.get("mode"), false)))
                .sub("demo", s -> s.playerOnly().permission("vystorm_core.admin")
                        .arg(Arg.word("mode").optional()).arg(Arg.word("backdrop").optional())
                        .executes(c -> demo.open(c.player(), c.get("mode"), c.get("backdrop"))))
                .build());
    }

    /** {@code /screen settings [WIDTHxHEIGHT]}: with a resolution it is saved directly, without one the settings screen opens. */
    void settings(Player player, String resolution) {
        if (resolution == null || resolution.isBlank()) { new ScreenSettings(core).open(player, null); return; }
        Double aspect = Vystorm.vystorm_core.screen.ScreenProfile.parseResolution(resolution);
        if (aspect == null) { lang.send(player, "screen.settings.custom-bad"); return; }
        ScreenProfiles.rememberResolution(player, resolution);
        var next = screens.displaySettings(player).withAspect(aspect);
        screens.saveProfile(player, next);
        lang.send(player, "screen.settings.saved", "aspect", ScreenSettings.aspectText(next.aspect()));
    }

    void close(Player player) {
        if (ScreenRuntime.get().session(player).isEmpty()) lang.send(player, "screen.none");
        else ScreenRuntime.get().close(player, ScreenInput.Reason.COMMAND);
    }

    /** {@code /screen classic [on|off]}: FLOATING screens with the crosshair as cursor, for players whose shader pack replaces Core's pointer shader. */
    void classic(Player player, String state) {
        boolean on = state == null ? !Vystorm.vystorm_core._uiMethods.settings.PlayerPrefs.bool(core, player, "screen.classic", false)
                : state.equalsIgnoreCase("on") || state.equalsIgnoreCase("an") || state.equalsIgnoreCase("true");
        Vystorm.vystorm_core._uiMethods.settings.PlayerPrefs.setBool(core, player, "screen.classic", on);
        lang.send(player, on ? "screen.classic.on" : "screen.classic.off");
    }

    /**
     * {@code /screen shader [auto|standard|shader]} (0.88.2, words: {@link ScreenPointerPref#parseShaderWord}) and the hidden
     * 0.76.0 form {@code /screen pointer [auto|shader|mirror]} (words: {@link ScreenPointerPref#parse}, "shader" = normal):
     * auto watches the clicks in both directions, standard keeps Core's normal pointer, shader inverts the controls; the last two are
     * never changed by the detection. Without a mode it tells the current one.
     */
    void pointer(Player player, String mode, boolean shaderWords) {
        // 0.88.2: the same three choices as the Pointer row in Display; applied to an open screen at once
        if (mode == null || mode.isBlank()) {
            String now = ScreenPointerPref.read(core, player);
            lang.send(player, "screen.pointer.current", "mode", ScreenPointerPref.shownMode(now));
            return;
        }
        ScreenPointerPref.Choice choice = shaderWords ? ScreenPointerPref.parseShaderWord(mode) : ScreenPointerPref.parse(mode);
        if (choice == null) { lang.send(player, "screen.pointer.usage"); return; }
        ScreenPointerPref.choose(core, player, choice);
        lang.send(player, "screen.pointer." + choice.key());
    }

    /** The prototype layout: panel 0.9 x 0.55 with a title, three buttons, one input row and a counter label. */
    static ScreenLayout layout(Lang lang, Player viewer) {
        return new ScreenLayout(0.9, 0.55, List.of(
                ScreenWidget.label("title", 0.05, 0.03, 0.8, 0.08, lang.component(viewer, "screen.demo.title")),
                ScreenWidget.button("hello", 0.05, 0.16, 0.25, 0.08, lang.component(viewer, "screen.demo.hello")),
                ScreenWidget.button("count", 0.325, 0.16, 0.25, 0.08, lang.component(viewer, "screen.demo.count")),
                ScreenWidget.button("close", 0.6, 0.16, 0.25, 0.08, lang.component(viewer, "screen.demo.close")),
                ScreenWidget.input("name", 0.05, 0.3, 0.8, 0.08, lang.component(viewer, "screen.demo.name", "name", "—")),
                ScreenWidget.label("counter", 0.05, 0.44, 0.8, 0.06, lang.component(viewer, "screen.demo.counter", "count", 0))));
    }

    /** The colour mode of {@code /screen demo html <mode>}, empty for none or an unknown word. */
    static java.util.Optional<Vystorm.vystorm_core.screen.html.internal.HtmlColourMode> htmlMode(String word) {
        return Vystorm.vystorm_core.screen.html.internal.HtmlColourMode.known(word)
                ? java.util.Optional.of(Vystorm.vystorm_core.screen.html.internal.HtmlColourMode.parse(word)) : java.util.Optional.empty();
    }

    void open(Player player, String mode, String fill) {
        if ("map".equalsIgnoreCase(mode)) { new ScreenMapDemo(lang, screens).open(player); return; }
        if ("panelmap".equalsIgnoreCase(mode)) { Vystorm.vystorm_core.panel.internal.PanelMapDemo.open(core, player); return; }   // 0.76.0 panel-map
        // screen canvas: "/screen demo paint holes" is the 26.3 map experiment (C0)
        if ("paint".equalsIgnoreCase(mode)) { new ScreenPaintDemo(lang, screens).open(player, "holes".equalsIgnoreCase(fill)); return; }
        if ("gif".equalsIgnoreCase(mode)) { new ScreenGifDemo(core, lang, screens).open(player, fill); return; }
        if ("html".equalsIgnoreCase(mode)) {   // 0.90.0 HTML screens; optional colour mode to compare
            Vystorm.vystorm_core.screen.html.internal.HtmlScreens.openDemo(core, player, htmlMode(fill).orElse(null));
            return;
        }
        if ("hud".equalsIgnoreCase(mode)) {
            var huds = Vystorm.vystorm_core.screen.Huds.of(core);
            huds.show(player, Vystorm.vystorm_core.screen.HudCard.of(org.bukkit.Material.IRON_PICKAXE, "Mining", "Lv 42", 0.63, "340 / 540 XP").withFooter("+12 XP"), 0);
            Vystorm.vystorm_core.schedule.TaskGroup.of(core, "screen-demo").entityLater(player, 60L, () -> huds.show(player, Vystorm.vystorm_core.screen.HudCard.of(org.bukkit.Material.IRON_PICKAXE, "Level up! Mining", "Lv 43", 0.0, "0 / 560 XP").withFooter("+5 % ore drops").highlighted(), 100));
            return;
        }
        if ("target".equalsIgnoreCase(mode)) {   // 0.82.0 HUD dock target view: the looked-at mob, else a stand-in zombie
            var dock = Vystorm.vystorm_core.screen.Dock.of(core);
            org.bukkit.entity.Entity seen = null;
            try { seen = player.getTargetEntity(24); } catch (RuntimeException | LinkageError olderApi) { }
            if (seen instanceof org.bukkit.entity.LivingEntity living) {
                dock.target(player, living, 200);
            } else {
                dock.target(player, Vystorm.vystorm_core.screen.DockTarget.of("Zombie", org.bukkit.entity.EntityType.ZOMBIE, 14, 20, 4)
                        .colour(Vystorm.vystorm_core.screen.DockColor.PURPLE), 200);
            }
            return;
        }
        if ("dock".equalsIgnoreCase(mode)) {   // 0.82.0 HUD dock: a two-slot and a one-slot demo tile, pinned for this player
            var dock = Vystorm.vystorm_core.screen.Dock.of(core);
            dock.register(Vystorm.vystorm_core.screen.DockTile.of("demo-quest", net.kyori.adventure.text.Component.text("Demo quest"), 2).refreshEvery(20), p -> {
                double share = (p.getWorld().getTime() % 2400) / 2400.0;
                return Vystorm.vystorm_core.screen.DockView.of(
                        Vystorm.vystorm_core.screen.DockLine.empty().icon(org.bukkit.Material.MAP).then("Find the old mine", Vystorm.vystorm_core.screen.DockColor.GOLD)
                                .right("2/5", Vystorm.vystorm_core.screen.DockColor.MUTED),
                        Vystorm.vystorm_core.screen.DockLine.text("Collect iron ore", Vystorm.vystorm_core.screen.DockColor.TEXT).right("7/12", Vystorm.vystorm_core.screen.DockColor.AQUA),
                        Vystorm.vystorm_core.screen.DockLine.progress(share, Vystorm.vystorm_core.screen.DockColor.GREEN, Math.round(share * 100) + " %"),
                        Vystorm.vystorm_core.screen.DockLine.text("Talk to the smith", Vystorm.vystorm_core.screen.DockColor.MUTED));
            });
            dock.register(Vystorm.vystorm_core.screen.DockTile.of("demo-left", net.kyori.adventure.text.Component.text("Demo left"), 1).onSide(Vystorm.vystorm_core.screen.DockSide.LEFT), p ->
                    Vystorm.vystorm_core.screen.DockView.of(Vystorm.vystorm_core.screen.DockLine.text("Left dock", Vystorm.vystorm_core.screen.DockColor.YELLOW)
                            .right("ok", Vystorm.vystorm_core.screen.DockColor.LIME), Vystorm.vystorm_core.screen.DockLine.text("second row", Vystorm.vystorm_core.screen.DockColor.PINK)));
            dock.pin(player, "demo-quest");
            dock.pin(player, "demo-left");
            return;
        }
        ScreenSpec.Backdrop backdrop = ScreenSpec.Backdrop.BLACK;
        if (fill != null) try { backdrop = ScreenSpec.Backdrop.valueOf(fill.toUpperCase(Locale.ROOT)); } catch (IllegalArgumentException unknown) { }
        ScreenSpec.Mode preferred = switch (mode == null ? "" : mode.toLowerCase(Locale.ROOT)) {
            case "pinned" -> ScreenSpec.Mode.PINNED;
            case "floating" -> ScreenSpec.Mode.FLOATING;
            default -> ScreenSpec.Mode.AUTO;
        };
        int[] count = { 0 };
        ScreenSpec spec = ScreenSpec.builder("vystorm_core:demo", layout(lang, player))
                .mode(preferred)
                .backdrop(backdrop)
                .onInput((session, input) -> handle(session, input, count))
                .fallback(p -> { })
                .build();
        ScreenOpenResult result = screens.open(player, spec);
        if (result.opened()) lang.send(player, "screen.demo.opened", "mode", result.mode().name().toLowerCase(Locale.ROOT));
        else if (ScreenRuntime.silentRefusal(result.refusedKey())) lang.send(player, result.refusedKey());   // 0.71.1: the others the runtime told
    }

    private void handle(ScreenSession session, ScreenInput input, int[] count) {
        Player player = session.player();
        if (!(input instanceof ScreenInput.Click click) || click.widgetId() == null) return;
        switch (click.widgetId()) {
            case "hello" -> lang.send(player, "screen.demo.hello-message");
            case "count" -> session.setText("counter", lang.component(player, "screen.demo.counter", "count", ++count[0]));
            case "close" -> session.close();
            case "name" -> askName(session);
            default -> { }
        }
    }

    private void askName(ScreenSession session) {
        Player player = session.player();
        DialogRequest request = new DialogRequest(lang.component(player, "screen.demo.name-title"), List.of(),
                List.of(DialogInput.text("name", lang.component(player, "screen.demo.name-label")).maxLength(32).build()),
                List.of(new DialogButton(lang.component(player, "screen.demo.name-ok"), (p, response) -> {
                    String name = response.getText("name");
                    if (session.isOpen()) session.setText("name", lang.component(p, "screen.demo.name", "name", name == null || name.isBlank() ? "—" : name));
                })),
                p -> session.isOpen(), () -> { });
        Vystorm.vystorm_core.main.getApi().dialogs().open(core, player, request);
    }
}
