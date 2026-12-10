package Vystorm.vystorm_core._uiMethods.settings;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.compat.dialog.DialogButton;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import Vystorm.vystorm_core.main;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

/** 0.84.0: the Features step of the setup dialog and {@code /vadmin setup <plugin|*> <choice>} from the console. */
class FirstRunGameplayTest {
    static final String NAME = "GameplayDemo";
    static final String CONFIG = """
            snow:
              enabled: true
            cold:
              enabled: true
              damage: false
            worlds:
            - world
            menu:
              enabled: true
            """;
    static final String SETUP = """
            {"version": 1, "intro": {"en": "Demo"}, "gameplay": {
              "groups": [
                {"id": "snow", "label": {"en": "Snow"}, "description": {"en": "Snow covers the land"}, "recommended": true, "switches": ["snow.enabled"]},
                {"id": "cold", "label": {"en": "Cold"}, "switches": ["cold.enabled", "cold.damage"], "inert": {"worlds": []}}],
              "presets": [{"id": "decoration", "label": {"en": "Only snow"}, "groups": ["snow"]}]}}
            """;
    static SetupDefinition.Target t(String path) { return new SetupDefinition.Target("config.yml", path); }

    @TempDir Path dir;
    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<main> core;
    private MockedStatic<ConfigEditor> configs;
    private Plugin plugin;
    private ConfigEditorService editor;
    private final Map<SetupDefinition.Target, Object> current = new HashMap<>();
    private final AtomicReference<DialogRequest> shown = new AtomicReference<>();
    private Player admin;
    private boolean registered = true;

    @BeforeEach void setUp() {
        plugin = mock(Plugin.class);
        when(plugin.getName()).thenReturn(NAME);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getDataFolder()).thenReturn(dir.toFile());
        when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getLogger("test"));
        when(plugin.getResource(anyString())).thenAnswer(call -> switch ((String) call.getArgument(0)) {
            case "setup.yml" -> new ByteArrayInputStream(SETUP.getBytes(StandardCharsets.UTF_8));
            case "config.yml" -> new ByteArrayInputStream(CONFIG.getBytes(StandardCharsets.UTF_8));
            default -> null;
        });
        var manager = mock(PluginManager.class);
        when(manager.getPlugins()).thenReturn(new Plugin[] {plugin});
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getPluginManager).thenReturn(manager);
        editor = mock(ConfigEditorService.class);
        // inert install: every gameplay switch off
        current.put(t("snow.enabled"), false);
        current.put(t("cold.enabled"), false);
        current.put(t("cold.damage"), false);
        current.put(t("worlds"), List.of());
        when(editor.value(any(), anyString(), anyString())).thenAnswer(call -> registered ? current.get(new SetupDefinition.Target(call.getArgument(1), call.getArgument(2))) : null);
        when(editor.applyBatch(any(), anyString(), anyMap())).thenReturn(true);
        configs = mockStatic(ConfigEditor.class);
        configs.when(ConfigEditor::service).thenReturn(editor);
        configs.when(() -> ConfigEditor.permission(any())).thenReturn("vystorm_core.config.gameplaydemo");
        var api = mock(API.class, RETURNS_DEEP_STUBS);
        var dialogs = api.dialogs();
        doAnswer(call -> { shown.set(call.getArgument(2)); return null; })
                .when(dialogs).open(nullable(Plugin.class), any(Player.class), any(DialogRequest.class));
        core = mockStatic(main.class);
        core.when(main::getApi).thenReturn(api);
        admin = mock(Player.class);
        when(admin.isOnline()).thenReturn(true);
        when(admin.hasPermission(anyString())).thenReturn(true);
        FirstRunSetup.useState(new SetupState(dir.resolve("setup-state.yml")));
    }
    @AfterEach void tearDown() {
        FirstRunSetup.useState(null);
        for (var m : new MockedStatic<?>[] {core, configs, bukkit}) if (m != null) m.close();
    }

    private static String label(DialogButton b) { return PlainTextComponentSerializer.plainText().serialize(b.label()); }
    private DialogButton button(String text) {
        return shown.get().buttons().stream().filter(b -> label(b).equals(text)).findFirst()
                .orElseThrow(() -> new AssertionError(text + " not in " + shown.get().buttons().stream().map(FirstRunGameplayTest::label).toList()));
    }
    private void click(String text) { button(text).action().accept(admin, null); }
    @SuppressWarnings("unchecked")
    private Map<SetupDefinition.Target, Object> applied(CommandSender by) {
        ArgumentCaptor<Map<SetupDefinition.Target, Object>> changes = ArgumentCaptor.forClass(Map.class);
        verify(editor).applyBatch(eq(by), eq(NAME), changes.capture());
        return changes.getValue();
    }
    private SetupState.Status status() { return new SetupState(dir.resolve("setup-state.yml")).status(NAME); }

    @Test void givenGameplayWhenSetupOpensThenTheFeaturesStepOffersShippedRecommendedPresetsChooseAndNothing() {
        FirstRunSetup.open(admin, NAME);
        assertEquals(List.of("Everything as shipped", "Use recommended", "Only snow", "Choose …", "Nothing for now", "Later", "Skip"),
                shown.get().buttons().stream().map(FirstRunGameplayTest::label).toList());
    }
    @Test void givenSetupReadBeforeEnableWhenTheFirstTickRunsThenThePluginsCurrentSetupIsUsed() {
        FirstRunSetup.open(admin, NAME);   // parsed and cached (as snapshot() does before the plugin enables)
        String later = SETUP.replace("Only snow", "Snow only");
        when(plugin.getResource(anyString())).thenAnswer(call -> switch ((String) call.getArgument(0)) {
            case "setup.yml" -> new ByteArrayInputStream(later.getBytes(StandardCharsets.UTF_8));
            case "config.yml" -> new ByteArrayInputStream(CONFIG.getBytes(StandardCharsets.UTF_8));
            default -> null;
        });
        var scheduler = mock(org.bukkit.scheduler.BukkitScheduler.class);
        bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
        var corePlugin = mock(Plugin.class);
        when(corePlugin.getLogger()).thenReturn(java.util.logging.Logger.getLogger("test"));
        FirstRunSetup.start(corePlugin);
        ArgumentCaptor<Runnable> tick = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).runTask(eq(corePlugin), tick.capture());
        tick.getValue().run();
        FirstRunSetup.open(admin, NAME);
        assertTrue(shown.get().buttons().stream().map(FirstRunGameplayTest::label).toList().contains("Snow only"));
        // leave the shared cache with the normal definition for the other tests
        when(plugin.getResource(anyString())).thenAnswer(call -> switch ((String) call.getArgument(0)) {
            case "setup.yml" -> new ByteArrayInputStream(SETUP.getBytes(StandardCharsets.UTF_8));
            case "config.yml" -> new ByteArrayInputStream(CONFIG.getBytes(StandardCharsets.UTF_8));
            default -> null;
        });
        tick.getValue().run();
    }
    @Test void givenEverythingAsShippedThenThePreviewRestoresJarDefaults() {
        FirstRunSetup.open(admin, NAME);
        click("Everything as shipped");
        click("Save changes");
        assertEquals(Map.of(t("snow.enabled"), true, t("cold.enabled"), true, t("worlds"), List.of("world")), applied(admin),
                "cold.damage is false in the jar and stays off");
        assertEquals(SetupState.Status.DONE, status());
    }
    @Test void givenPresetThenOnlyItsGroupsAreSwitchedOn() {
        FirstRunSetup.open(admin, NAME);
        click("Only snow");
        click("Save changes");
        assertEquals(Map.of(t("snow.enabled"), true), applied(admin));
    }
    @Test void givenChooseWhenOneGroupIsTickedThenOnlyThatGroupIsSwitchedOn() {
        FirstRunSetup.open(admin, NAME);
        click("Choose …");
        assertEquals("Snow covers the land", PlainTextComponentSerializer.plainText().serialize(button("☐ Snow").tooltip()));
        click("☐ Cold");
        click("Next");
        click("Save changes");
        assertEquals(Map.of(t("cold.enabled"), true, t("worlds"), List.of("world")), applied(admin));
    }
    @Test void givenNothingForNowThenNothingChangesAndTheSetupIsDone() {
        FirstRunSetup.open(admin, NAME);
        click("Nothing for now");
        click("Finish");
        verify(editor, never()).applyBatch(any(), anyString(), anyMap());
        assertEquals(SetupState.Status.DONE, status());
    }
    @Test void givenSkipThenTheValuesStayAsTheyAre() {
        FirstRunSetup.open(admin, NAME);
        click("Skip");
        verify(editor, never()).applyBatch(any(), anyString(), anyMap());
        assertEquals(SetupState.Status.SKIPPED, status());
        // the answer says the values stay as they are now (0.85.0: on by default, off only with setup.unattended: ask)
        ArgumentCaptor<net.kyori.adventure.text.Component> said = ArgumentCaptor.forClass(net.kyori.adventure.text.Component.class);
        verify(admin, atLeastOnce()).sendMessage(said.capture());
        String text = PlainTextComponentSerializer.plainText().serialize(said.getValue());
        assertTrue(text.contains("stay as they are now") && text.contains("/vadmin features " + NAME), text);
    }
    @Test void givenConsoleChoiceThenItIsAppliedThroughTheEditorAndTheSetupIsDone() {
        var console = mock(CommandSender.class);
        when(console.hasPermission(anyString())).thenReturn(true);
        FirstRunSetup.console(console, NAME.toLowerCase(), "all");
        assertEquals(Map.of(t("snow.enabled"), true, t("cold.enabled"), true, t("worlds"), List.of("world")), applied(console));
        assertEquals(SetupState.Status.DONE, status());
    }
    @Test void givenUnknownChoiceThenNothingIsWritten() {
        var console = mock(CommandSender.class);
        when(console.hasPermission(anyString())).thenReturn(true);
        FirstRunSetup.console(console, "*", "everything");
        verify(editor, never()).applyBatch(any(), anyString(), anyMap());
        assertNull(status());
        assertEquals(List.of("all", "recommended", "none", "decoration"), FirstRunSetup.choices(console, "*"));
    }
    @Test void givenFileNotRegisteredWithTheEditorThenTheConsoleWritesTheFileForTheNextStart() throws Exception {
        registered = false;
        var console = mock(CommandSender.class);
        when(console.hasPermission(anyString())).thenReturn(true);
        Files.writeString(dir.resolve("config.yml"), "snow:\n  enabled: false\ncold:\n  enabled: false\n  damage: false\nworlds: []\n");
        FirstRunSetup.console(console, "*", "recommended");
        verify(editor, never()).applyBatch(any(), anyString(), anyMap());
        var saved = YamlConfiguration.loadConfiguration(dir.resolve("config.yml").toFile());
        assertTrue(saved.getBoolean("snow.enabled"));
        assertFalse(saved.getBoolean("cold.enabled"));
        assertEquals(SetupState.Status.DONE, status());
    }
    @Test void givenPendingSetupThenAdminsGetTheHintAndPlayersDoNot() throws Exception {
        var state = new SetupState(dir.resolve("setup-state.yml"));
        state.observe(NAME, false);
        FirstRunSetup.useState(state);
        assertTrue(new SettingsInterface() {
            public void register(Plugin o, SettingsSection s) {} public void unregister(Plugin o) {}
            public List<SettingsSection> sections(Player p, SettingScope s) { return List.of(); }
            public void openOverview(Player p) {} public void openScope(Player p, SettingScope s) {}
            public boolean openSection(Player p, String k) { return false; } public List<String> keys(Player p) { return List.of(); }
            public void clear() {}
        }.setupPending(plugin));
        assertNotNull(FirstRunSetup.hint(admin, plugin));
        var player = mock(Player.class);
        assertNull(FirstRunSetup.hint(player, plugin));
        state.mark(NAME, SetupState.Status.DONE);
        assertNull(FirstRunSetup.hint(admin, plugin));
    }
}
