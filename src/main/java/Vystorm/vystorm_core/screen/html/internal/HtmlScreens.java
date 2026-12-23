package Vystorm.vystorm_core.screen.html.internal;

import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core.lang.Localization;
import Vystorm.vystorm_core.schedule.TaskGroup;
import Vystorm.vystorm_core.screen.HtmlScreen;
import Vystorm.vystorm_core.screen.HtmlScreenHandle;
import Vystorm.vystorm_core.screen.ScreenOpenResult;
import Vystorm.vystorm_core.screen.ScreenSession;
import Vystorm.vystorm_core.screen.ScreenSpec;
import Vystorm.vystorm_core.screen.Screens;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Optional;
import java.util.function.Consumer;

/** Server side of HTML screens: opens sessions with the real scheduler, prompts, language and screen runtime. */
public final class HtmlScreens {
    private static final HtmlRenderer RENDERER = new HtmlRenderer();
    private static volatile TaskGroup tasks;
    private static volatile java.util.function.Supplier<HtmlColourMode> configured = () -> HtmlColourMode.PALETTE;
    private static volatile java.util.function.Predicate<Player> canvasDrawn = player -> true;

    private HtmlScreens() { }

    /**
     * Called by Core on enable: task group, the configured colour mode, which clients draw the canvas, and one small
     * render so the first player gets no cold start.
     */
    public static void enable(Plugin core, java.util.function.Supplier<HtmlColourMode> mode, java.util.function.Predicate<Player> drawn) {
        tasks = TaskGroup.of(core, "html-screens");
        if (mode != null) configured = mode;
        if (drawn != null) canvasDrawn = drawn;
        tasks.async(() -> {
            try {
                RENDERER.render("<p>Vystorm</p>", "", HtmlAssets.of(core), 128, HtmlRenderer.Limits.DEFAULT);
            } catch (HtmlRenderException | LinkageError e) {
                core.getLogger().warning("HTML screens unavailable: " + e);
            }
        });
    }

    public static HtmlScreenHandle open(Plugin owner, Player player, HtmlScreen screen) {
        return open(owner, player, screen, null);
    }

    /** {@code mode} null = the configured colour mode; the demo passes one to compare modes. */
    static HtmlScreenHandle open(Plugin owner, Player player, HtmlScreen screen, HtmlColourMode mode) {
        HtmlSession session = new HtmlSession(player, screen, RENDERER, new ServerPlatform(owner, player, screen, mode));
        session.open();
        return session;
    }

    /** {@code /screen demo html [palette|truecolor|map]}: Core's demo page; clicks are reported in chat. */
    public static void openDemo(Plugin core, Player player, HtmlColourMode mode) {
        var lang = Localization.get().core();
        HtmlScreen demo = HtmlScreen.fromResource("demo", core, "screens/html/demo.html")
                .onAction((handle, action) -> lang.send(player, "screen.demo.html-action", "element", action.elementId(),
                        "form", action.form().toString()))
                .build();
        open(core, player, demo, mode);
    }

    private static TaskGroup tasks() {
        TaskGroup group = tasks;
        if (group == null) tasks = group = TaskGroup.of(JavaPlugin.getProvidingPlugin(HtmlScreens.class), "html-screens");
        return group;
    }

    private record ServerPlatform(Plugin owner, Player player, HtmlScreen screen, HtmlColourMode mode) implements HtmlSession.Platform {
        @Override public ScreenOpenResult open(ScreenSpec spec) {
            return Screens.of(owner).open(player, spec, "html:" + owner.getName() + ":" + screen.id(), p -> HtmlScreens.open(owner, p, screen));
        }
        @Override public Optional<ScreenSession> session() { return Screens.of(owner).session(player); }
        @Override public void async(Runnable work) { tasks().async(work); }
        @Override public void onPlayer(Runnable work) { if (player.isOnline()) tasks().runFor(player, work); }
        @Override public void later(long ticks, Runnable work) { if (player.isOnline()) tasks().entityLater(player, ticks, work); }
        @Override public void prompt(String title, String initial, Consumer<String> submit) {
            CoreApi.api().ifPresent(api -> api.dialogs().prompt(owner, player, title, title, initial,
                    typed -> onPlayer(() -> submit.accept(typed)), () -> { }, p -> p.isOnline()));
        }
        @Override public String resolve(String ref) { return Localization.get().resolve(player, ref); }
        @Override public boolean admin() { return player.hasPermission("vystorm_core.admin"); }
        @Override public Object errorText(String screenId, String reason) {
            return Localization.get().core().component(player, "screen.html-error", "screen", screenId, "reason", reason);
        }
        @Override public void fallback() { if (screen.fallback() != null) screen.fallback().accept(player); }
        @Override public boolean canvasPossible() { return canvasDrawn.test(player); }
        @Override public void dialog(String title, String text, java.util.List<HtmlSession.DialogField> fields, java.util.List<String> buttons,
                                     java.util.function.BiConsumer<String, java.util.Map<String, String>> clicked) {
            CoreApi.api().ifPresent(api -> {
                var dialogs = api.dialogs();
                java.util.List<Vystorm.vystorm_core.compat.dialog.DialogInput> inputs = new java.util.ArrayList<>();
                for (HtmlSession.DialogField field : fields) inputs.add(field.toggle()
                        ? Vystorm.vystorm_core.compat.dialog.DialogInput.bool(field.key(), net.kyori.adventure.text.Component.text(field.label()))
                                .initial(Boolean.parseBoolean(field.initial())).build()
                        : Vystorm.vystorm_core.compat.dialog.DialogInput.text(field.key(), net.kyori.adventure.text.Component.text(field.label()))
                                .initial(field.initial()).build());
                java.util.List<Vystorm.vystorm_core.compat.dialog.DialogButton> dialogButtons = new java.util.ArrayList<>();
                for (String label : buttons) dialogButtons.add(new Vystorm.vystorm_core.compat.dialog.DialogButton(
                        net.kyori.adventure.text.Component.text(label), (p, response) -> {
                            java.util.Map<String, String> entered = new java.util.LinkedHashMap<>();
                            for (HtmlSession.DialogField field : fields) {
                                if (field.toggle()) { Boolean on = response.getBoolean(field.key()); if (on != null) entered.put(field.key(), on.toString()); }
                                else { String typed = response.getText(field.key()); if (typed != null) entered.put(field.key(), typed); }
                            }
                            onPlayer(() -> clicked.accept(label, entered));
                        }));
                dialogs.open(owner, player, new Vystorm.vystorm_core.compat.dialog.DialogRequest(net.kyori.adventure.text.Component.text(title),
                        java.util.List.of(Vystorm.vystorm_core.compat.dialog.DialogBody.plainMessage(net.kyori.adventure.text.Component.text(text))),
                        inputs, dialogButtons, p -> p.isOnline(), () -> { }));
            });
        }
        @Override public HtmlAssets assets() { return HtmlAssets.of(owner); }
        @Override public TileEncoder encoder() {
            return (mode != null ? mode : configured.get()).encoderFor(canvasDrawn.test(player), Vystorm.vystorm_core.pack.ResourcePacks.clientFormat(player));
        }
    }
}
