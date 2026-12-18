package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core.compat.dialog.DialogButton;
import Vystorm.vystorm_core.compat.dialog.DialogInput;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.lang.Localization;
import Vystorm.vystorm_core.screen.ScreenInput;
import Vystorm.vystorm_core.screen.ScreenLayout;
import Vystorm.vystorm_core.screen.ScreenProfile;
import Vystorm.vystorm_core.screen.ScreenSession;
import Vystorm.vystorm_core.screen.ScreenSpec;
import Vystorm.vystorm_core.screen.ScreenWidget;
import Vystorm.vystorm_core.screen.Screens;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Display settings screen ({@code /screen settings}, "Display" in the menu screen; since 0.57.0): aspect ratio presets
 * or the player's own resolution, field of view and UI size. Every change is saved at once; screens opened afterwards
 * use the new values.
 */
public final class ScreenSettings {
    /** Aspect presets: label, width, height. */
    static final String[][] PRESETS = { { "4:3", "4", "3" }, { "16:10", "16", "10" }, { "16:9", "16", "9" }, { "21:9", "21", "9" }, { "32:9", "32", "9" } };
    static final double WIDTH = 1.25, HEIGHT = 1.0;
    static final int FOV_STEP = 5;
    static final double SCALE_STEP = 0.1;

    private final Plugin core;
    private final Lang lang;

    public ScreenSettings(Plugin core) {
        this.core = core;
        this.lang = Localization.get().core();
    }

    /** Opens the settings; {@code done} runs after "Done" (null: just close). */
    public void open(Player player, Consumer<Player> done) {
        Screens screens = Screens.of(core);
        ScreenProfile[] profile = { screens.displaySettings(player) };   // 0.88.4: the real settings (layouts get the FOV 70 profile)
        ScreenSpec spec = ScreenSpec.builder("vystorm_core:screen-settings", layout(player, profile[0]))
                .backdrop(ScreenSpec.Backdrop.BLACK)
                .onInput((session, input) -> handle(session, input, profile, done))
                .fallback(p -> fallback(p, done))
                .build();
        screens.open(player, spec);
    }

    void fallback(Player player, Consumer<Player> done) {
        ScreenProfile current = Screens.of(core).displaySettings(player);
        var inputs = List.of(
                DialogInput.text("aspect", lang.component(player, "screen.settings.aspect")).initial(aspectText(current.aspect())).maxLength(24).build(),
                DialogInput.numberRange("fov", lang.component(player, "screen.settings.fov-label"), ScreenProfile.MIN_FOV, ScreenProfile.MAX_FOV)
                        .initial((float) current.fov()).step(1f).build(),
                DialogInput.numberRange("scale", lang.component(player, "screen.settings.scale-label"), 60, 160)
                        .initial((float) Math.round(current.scale() * 100)).step(1f).build());
        var buttons = List.of(new DialogButton(lang.component(player, "screen.settings.done"), (p, r) -> {
            Double aspect = ScreenProfile.parseResolution(r.getText("aspect"));
            if (aspect == null || !Double.isFinite(aspect)) {
                lang.send(p, "screen.settings.custom-bad");
                fallback(p, done);
                return;
            }
            ScreenProfiles.rememberResolution(p, r.getText("aspect"));
            Screens.of(core).saveProfile(p, new ScreenProfile(aspect, Math.round(r.getFloat("fov")), r.getFloat("scale") / 100.0));
            if (done != null) done.accept(p);
        }), new DialogButton(lang.component(player, "qol.reset-display"), (p, r) -> {
            Vystorm.vystorm_core._uiMethods.settings.PlayerPrefs.clear(core, p, "screen.pixel-height");
            Vystorm.vystorm_core._uiMethods.settings.PlayerPrefs.clear(core, p, ScreenBackground.STYLE);
            Vystorm.vystorm_core._uiMethods.settings.PlayerPrefs.clear(core, p, ScreenBackground.LEVEL);
            Screens.of(core).saveProfile(p, ScreenProfile.DEFAULT);
            fallback(p, done);
        }));
        Vystorm.vystorm_core.main.getApi().dialogs().open(core, player, new DialogRequest(lang.component(player, "screen.settings.title"),
                List.of(), inputs, buttons, Player::isOnline, () -> {}));
    }

    ScreenLayout layout(Player player, ScreenProfile profile) {
        double s = 1.0, m = 0.05, row = 0.1, w = WIDTH;
        List<ScreenWidget> widgets = new ArrayList<>();
        widgets.add(ScreenWidget.label("title", m, 0.03, w - 2 * m, 0.08, lang.component(player, "screen.settings.title")));
        widgets.add(ScreenWidget.label("current", m, 0.13, w - 2 * m, 0.045, lang.component(player, "screen.settings.current",
                "aspect", aspectText(profile.aspect()), "fov", profile.fov(), "scale", Math.round(profile.scale() * 100))));
        // aspect presets + own resolution
        widgets.add(ScreenWidget.label("aspect-label", m, 0.22, 0.3, 0.05, lang.component(player, "screen.settings.aspect")));
        double bw = (w - 2 * m - 0.32) / (PRESETS.length + 1);
        for (int i = 0; i < PRESETS.length; i++) {
            String id = "aspect:" + i;
            ScreenWidget b = ScreenWidget.button(id, m + 0.32 + i * bw, 0.21, bw - 0.01, 0.07, PRESETS[i][0]);
            widgets.add(b);
        }
        widgets.add(ScreenWidget.button("custom", m + 0.32 + PRESETS.length * bw, 0.21, bw - 0.01, 0.07, lang.component(player, "screen.settings.custom")));
        // field of view
        double y = 0.21 + row + 0.02;
        widgets.add(ScreenWidget.label("fov-label", m, y + 0.01, 0.3, 0.05, lang.component(player, "screen.settings.fov-label")));
        widgets.add(ScreenWidget.button("fov-", m + 0.32, y, 0.1, 0.07, "−"));
        widgets.add(ScreenWidget.label("fov", m + 0.44, y + 0.01, 0.3, 0.05, lang.component(player, "screen.settings.fov", "fov", profile.fov())));
        widgets.add(ScreenWidget.button("fov+", m + 0.76, y, 0.1, 0.07, "+"));
        // UI size
        y += row;
        widgets.add(ScreenWidget.label("scale-label", m, y + 0.01, 0.3, 0.05, lang.component(player, "screen.settings.scale-label")));
        widgets.add(ScreenWidget.button("scale-", m + 0.32, y, 0.1, 0.07, "−"));
        widgets.add(ScreenWidget.label("scale", m + 0.44, y + 0.01, 0.3, 0.05, lang.component(player, "screen.settings.scale", "scale", Math.round(profile.scale() * 100))));
        widgets.add(ScreenWidget.button("scale+", m + 0.76, y, 0.1, 0.07, "+"));
        // background behind screens: the dark room (default) or see-through with three darkness levels
        ScreenBackground.Style style = background(player);
        y += row;
        widgets.add(ScreenWidget.label("background-label", m, y + 0.01, 0.3, 0.05, lang.component(player, "screen.settings.background-label")));
        double half = (w - 2 * m - 0.32) / 2;
        for (ScreenBackground.Style option : ScreenBackground.Style.values()) {
            int i = option == ScreenBackground.Style.DARK ? 0 : 1;
            widgets.add(ScreenWidget.button("background:" + option.key(), m + 0.32 + i * half, y, half - 0.01, 0.07,
                    lang.component(player, "screen.settings.background-" + option.key())).withTextHeight(0.045).withSelected(option == style));
        }
        y += row;
        int level = ScreenBackground.level(core, player);
        widgets.add(ScreenWidget.label("darkness-label", m, y + 0.01, 0.3, 0.05, lang.component(player, "screen.settings.darkness-label")));
        double third = (w - 2 * m - 0.32) / ScreenBackground.LEVELS.length;
        for (int i = 0; i < ScreenBackground.LEVELS.length; i++) {
            widgets.add(ScreenWidget.button("darkness:" + i, m + 0.32 + i * third, y, third - 0.01, 0.07,
                    lang.component(player, "screen.settings.darkness-" + i)).withTextHeight(0.045).withSelected(style == ScreenBackground.Style.SEE_THROUGH && i == level));
        }
        // 0.88.2 (owner): the pointer: auto (watched both ways), normal shader pointer, inverted (for shader packs)
        y += row;
        ScreenPointerPref.Choice pointer = ScreenPointerPref.choice(ScreenPointerPref.read(core, player));
        widgets.add(ScreenWidget.label("pointer-label", m, y + 0.01, 0.3, 0.05, lang.component(player, "screen.settings.pointer-label")));
        ScreenPointerPref.Choice[] choices = ScreenPointerPref.Choice.values();
        double each = (w - 2 * m - 0.32) / choices.length;
        for (int i = 0; i < choices.length; i++) {
            widgets.add(ScreenWidget.button(POINTER + choices[i].key(), m + 0.32 + i * each, y, each - 0.01, 0.07,
                    lang.component(player, "screen.settings.pointer-" + choices[i].key())).withTextHeight(0.045).withSelected(choices[i] == pointer));
        }
        // hint and done
        widgets.add(ScreenWidget.label("hint", m, HEIGHT - 0.19, w - 2 * m, 0.045, lang.component(player, "screen.settings.hint")));
        widgets.add(ScreenWidget.button("done", w / 2 - 0.15, HEIGHT - 0.12, 0.3, 0.08, lang.component(player, "screen.settings.done")));
        return new ScreenLayout(w * s, HEIGHT * s, widgets);
    }

    /** Saves a click on a background or darkness button (a darkness level also picks see-through); false for other widgets. */
    boolean chooseBackground(Player player, String widgetId) {
        if (widgetId.startsWith("darkness:")) {
            ScreenBackground.saveLevel(core, player, Integer.parseInt(widgetId.substring(9)));
            ScreenBackground.saveStyle(core, player, ScreenBackground.Style.SEE_THROUGH);
            return true;
        }
        if (!widgetId.startsWith("background:")) return false;
        ScreenBackground.saveStyle(core, player, ScreenBackground.Style.parse(widgetId.substring(11)));
        return true;
    }

    /** Widget id prefix of the Pointer row (0.88.2): pointer:auto, pointer:shader, pointer:mirror. */
    static final String POINTER = "pointer:";

    /** Saves a click on a Pointer button and applies it to the open screen; false for other widgets. */
    boolean choosePointer(Player player, String widgetId) {
        if (!widgetId.startsWith(POINTER)) return false;
        ScreenPointerPref.Choice choice = ScreenPointerPref.parse(widgetId.substring(POINTER.length()));
        if (choice == null) return false;
        ScreenPointerPref.choose(core, player, choice);
        return true;
    }

    /** The player's background style (his choice, else the server default); dark when screens are not running. */
    private ScreenBackground.Style background(Player player) {
        try { return ScreenRuntime.get().backgroundStyle(player); }
        catch (RuntimeException | LinkageError notRunning) { return ScreenBackground.style(core, player, ScreenBackground.Style.DARK); }
    }

    static String aspectText(double aspect) {
        for (String[] preset : PRESETS) if (Math.abs(aspect - Double.parseDouble(preset[1]) / Double.parseDouble(preset[2])) < 0.01) return preset[0];
        return String.format(Locale.ROOT, "%.2f:1", aspect);
    }

    /** New profile after clicking {@code widgetId}, or null when the click changes nothing. */
    static ScreenProfile apply(ScreenProfile profile, String widgetId) {
        if (widgetId == null) return null;
        if (widgetId.startsWith("aspect:")) {
            String[] preset = PRESETS[Integer.parseInt(widgetId.substring(7))];
            return profile.withAspect(Double.parseDouble(preset[1]) / Double.parseDouble(preset[2]));
        }
        return switch (widgetId) {
            case "fov-" -> profile.withFov(profile.fov() - FOV_STEP);
            case "fov+" -> profile.withFov(profile.fov() + FOV_STEP);
            case "scale-" -> profile.withScale(Math.round((profile.scale() - SCALE_STEP) * 10) / 10.0);
            case "scale+" -> profile.withScale(Math.round((profile.scale() + SCALE_STEP) * 10) / 10.0);
            default -> null;
        };
    }

    private void handle(ScreenSession session, ScreenInput input, ScreenProfile[] profile, Consumer<Player> done) {
        if (!(input instanceof ScreenInput.Click click) || click.widgetId() == null) return;
        Player player = session.player();
        switch (click.widgetId()) {
            case "done" -> {
                session.close();
                if (done != null) done.accept(player);
            }
            case "custom" -> askResolution(session, profile);
            default -> {
                if (chooseBackground(player, click.widgetId())) {
                    open(player, done);   // opened again, so the new background shows at once behind this screen
                    return;
                }
                if (choosePointer(player, click.widgetId())) {
                    session.setLayout(layout(player, profile[0]));   // the chosen button lights up; the pointer already switched
                    return;
                }
                ScreenProfile next = apply(profile[0], click.widgetId());
                if (next == null || next.equals(profile[0])) return;
                update(session, profile, next);
            }
        }
    }

    private void update(ScreenSession session, ScreenProfile[] profile, ScreenProfile next) {
        profile[0] = next;
        Screens.of(core).saveProfile(session.player(), next);
        session.setLayout(layout(session.player(), next));
    }

    private void askResolution(ScreenSession session, ScreenProfile[] profile) {
        Player player = session.player();
        DialogRequest request = new DialogRequest(lang.component(player, "screen.settings.custom-title"),
                List.of(),
                List.of(DialogInput.text("resolution", lang.component(player, "screen.settings.custom-label")).maxLength(16).build()),
                List.of(new DialogButton(lang.component(player, "screen.settings.custom-ok"), (p, response) -> {
                    Double aspect = ScreenProfile.parseResolution(response.getText("resolution"));
                    if (aspect == null) { lang.send(p, "screen.settings.custom-bad"); return; }
                    ScreenProfiles.rememberResolution(p, response.getText("resolution"));
                    if (session.isOpen()) update(session, profile, profile[0].withAspect(aspect));
                    else Screens.of(core).saveProfile(p, profile[0].withAspect(aspect));
                })),
                p -> true, () -> { });
        Vystorm.vystorm_core.main.getApi().dialogs().open(core, player, request);
    }

    /** Keeps the profile's text for tests: "16:9 · 70° · 100 %". */
    static String summary(ScreenProfile profile) {
        return aspectText(profile.aspect()) + " · " + profile.fov() + "° · " + Math.round(profile.scale() * 100) + " %";
    }

    static Component plain(String text) { return Component.text(text); }
}
