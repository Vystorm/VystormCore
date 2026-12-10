package Vystorm.vystorm_core._uiMethods.settings;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 0.84.0 "installed inert": what Core writes before a plugin enables (fresh install, unattended, update). */
class GameplayInstallTest {
    @TempDir Path dir;

    static final String JAR_CONFIG = """
            # Snow settings
            snow:
              # Snow slowly covers the land
              enabled: true
              depth: 8
            # Worlds with winter
            worlds:
            - world
            menu:
              enabled: true
            """;
    static final String SETUP = """
            {"version": 1, "gameplay": {"groups": [
              {"id": "snow", "label": {"en": "Snow"}, "recommended": true, "switches": ["snow.enabled"], "inert": {"worlds": []}}
            ]}}
            """;
    static final String SETUP_V2 = SETUP.replace("\"switches\": [\"snow.enabled\"]", "\"switches\": [\"snow.enabled\", \"storms.enabled\"]");

    private Path plugin() { return dir.resolve("plugins/Winter"); }
    private SetupState state() { return new SetupState(dir.resolve("setup-state.yml")); }
    private static Function<String, String> jar(String config) { return file -> file.equals("config.yml") ? config : null; }
    private static Function<SetupDefinition.Target, Object> defaults(String config) {
        YamlConfiguration yaml = new YamlConfiguration();
        try { yaml.loadFromString(config); } catch (Exception e) { throw new IllegalStateException(e); }
        return t -> yaml.isConfigurationSection(t.path()) ? null : yaml.get(t.path());
    }
    private static SetupDefinition definition(String setup, String config) throws Exception { return SetupDefinition.parse(setup, defaults(config), p -> false); }
    private GameplayInstall.Result prepare(String setup, String config, String unattended) throws Exception {
        return GameplayInstall.prepare("Winter", plugin(), jar(config), definition(setup, config), state(), unattended, defaults(config));
    }
    private YamlConfiguration config() { return YamlConfiguration.loadConfiguration(plugin().resolve("config.yml").toFile()); }

    @Test void givenFreshInstallWhenPreparedThenGameplayIsOffInertSetAndCommentsKept() throws Exception {
        var result = prepare(SETUP, JAR_CONFIG, null);
        assertEquals(GameplayInstall.Kind.INERT, result.kind());
        assertEquals(1, result.count());
        var text = Files.readString(plugin().resolve("config.yml"));
        assertTrue(text.contains("# Snow slowly covers the land"), text);
        assertFalse(config().getBoolean("snow.enabled"));
        assertEquals(List.of(), config().getList("worlds"));
        assertEquals(8, config().getInt("snow.depth"), "everything else as shipped");
        assertTrue(config().getBoolean("menu.enabled"), "menus stay on");
        assertTrue(state().pending("Winter"));
        assertEquals(java.util.Set.of("config.yml:snow.enabled"), state().known("Winter"));
    }
    @Test void givenRestartWhilePendingThenNothingIsWrittenAgain() throws Exception {
        prepare(SETUP, JAR_CONFIG, null);
        Files.writeString(plugin().resolve("config.yml"), Files.readString(plugin().resolve("config.yml")).replace("enabled: false", "enabled: true"));
        assertEquals(GameplayInstall.Kind.NOTHING, prepare(SETUP, JAR_CONFIG, null).kind());
        assertTrue(config().getBoolean("snow.enabled"), "the admin's own change stays");
    }
    @Test void givenExistingConfigWhenPreparedThenNothingIsRewritten() throws Exception {
        Files.createDirectories(plugin());
        String old = "snow:\n  enabled: true\n";
        Files.writeString(plugin().resolve("config.yml"), old);
        assertEquals(GameplayInstall.Kind.NOTHING, prepare(SETUP, JAR_CONFIG, null).kind());
        assertEquals(old, Files.readString(plugin().resolve("config.yml")));
        assertEquals(SetupState.Status.EXISTING, state().status("Winter"));
        assertEquals(java.util.Set.of("config.yml:snow.enabled"), state().known("Winter"), "first sight only records the switches");
    }
    @Test void givenDataFilesButNoConfigThenTheInstallCountsAsExisting() throws Exception {
        Files.createDirectories(plugin().resolve("data"));
        Files.writeString(plugin().resolve("data/chunks.dat"), "x");
        assertTrue(GameplayInstall.existing(plugin()));
        assertEquals(GameplayInstall.Kind.NOTHING, prepare(SETUP, JAR_CONFIG, null).kind());
        assertFalse(Files.exists(plugin().resolve("config.yml")));
        assertEquals(SetupState.Status.EXISTING, state().status("Winter"));
    }
    @Test void givenOnlyLanguageFilesThenTheInstallIsStillFresh() throws Exception {
        Files.createDirectories(plugin().resolve("lang"));
        Files.writeString(plugin().resolve("lang/en.yml"), "a: b");
        assertFalse(GameplayInstall.existing(plugin()));
        assertFalse(GameplayInstall.existing(dir.resolve("plugins/Missing")));
        assertEquals(GameplayInstall.Kind.INERT, prepare(SETUP, JAR_CONFIG, null).kind());
    }
    @Test void givenUnattendedAllWhenFreshThenNothingIsWrittenAndTheSetupIsDone() throws Exception {
        var result = prepare(SETUP, JAR_CONFIG, "all");
        assertEquals(GameplayInstall.Kind.UNATTENDED, result.kind());
        assertEquals(0, result.count());
        assertFalse(Files.exists(plugin().resolve("config.yml")), "jar defaults: the plugin writes its own config");
        assertEquals(SetupState.Status.DONE, state().status("Winter"));
    }
    @Test void givenUnattendedNoneOrRecommendedThenThoseValuesAreWritten() throws Exception {
        assertEquals(GameplayInstall.Kind.UNATTENDED, prepare(SETUP, JAR_CONFIG, "none").kind());
        assertFalse(config().getBoolean("snow.enabled"));
        assertEquals(SetupState.Status.DONE, state().status("Winter"));
        // a second plugin folder with recommended (the snow group is recommended): shipped values, nothing to write
        var other = GameplayInstall.prepare("Other", dir.resolve("plugins/Other"), jar(JAR_CONFIG), definition(SETUP, JAR_CONFIG), state(), "recommended", defaults(JAR_CONFIG));
        assertEquals(0, other.count());
    }
    @Test void givenSetupWithoutGameplayThenUnattendedLeavesItsQuestionsOpen() throws Exception {
        String questions = """
                {"version": 1, "questions": [{"id": "d", "text": {"en": "Depth"}, "type": "number", "target": "config.yml:snow.depth"}]}
                """;
        assertEquals(GameplayInstall.Kind.NOTHING, prepare(questions, JAR_CONFIG, null).kind());
        assertTrue(state().pending("Winter"), "ask: the questions stay open");
        assertFalse(Files.exists(plugin().resolve("config.yml")));
    }
    @Test void givenSetupWithoutGameplayWhenFreshWithDefaultThenNothingIsLeftOpen() throws Exception {
        String questions = """
                {"version": 1, "questions": [{"id": "d", "text": {"en": "Depth"}, "type": "number", "target": "config.yml:snow.depth"}]}
                """;
        assertEquals(GameplayInstall.Kind.NOTHING, prepare(questions, JAR_CONFIG, "all").kind());
        assertEquals(SetupState.Status.DONE, state().status("Winter"), "jar defaults apply: no join hint");
        assertFalse(Files.exists(plugin().resolve("config.yml")));
    }
    @Test void givenOpenQuestionOnlySetupFromAnEarlierStartThenItIsClosedOnce() throws Exception {
        String questions = """
                {"version": 1, "questions": [{"id": "d", "text": {"en": "Depth"}, "type": "number", "target": "config.yml:snow.depth"}]}
                """;
        prepare(questions, JAR_CONFIG, null);                     // 0.84.0 / ask: left open
        assertTrue(state().pending("Winter"));
        assertEquals(GameplayInstall.Kind.NOTHING, prepare(questions, JAR_CONFIG, "all").kind());
        assertEquals(SetupState.Status.DONE, state().status("Winter"), "no more join hints");
        assertFalse(Files.exists(plugin().resolve("config.yml")), "nothing written");
    }
    @Test void givenInertInstallFrom084WhenDefaultThenItIsSwitchedOnOnce() throws Exception {
        prepare(SETUP, JAR_CONFIG, null);                         // 0.84.0: installed inert, setup still open
        var result = GameplayInstall.prepare("Winter", plugin(), jar(JAR_CONFIG), definition(SETUP, JAR_CONFIG), state(), "all", defaults(JAR_CONFIG), p -> false, "0.85.0");
        assertEquals(GameplayInstall.Kind.MIGRATED, result.kind());
        assertTrue(config().getBoolean("snow.enabled"));
        assertEquals(List.of("world"), config().getList("worlds"));
        assertEquals(SetupState.Status.DONE, state().status("Winter"));
        assertEquals("0.85.0", state().migrated("Winter"));
        // the admin switches it off later: the next start leaves it alone
        Files.writeString(plugin().resolve("config.yml"), Files.readString(plugin().resolve("config.yml")).replace("enabled: true", "enabled: false"));
        assertEquals(GameplayInstall.Kind.NOTHING, prepare(SETUP, JAR_CONFIG, "all").kind());
        assertFalse(config().getBoolean("snow.enabled"));
    }
    @Test void givenInertInstallWithAnAdminChangeInTheFileThenItIsLeftAlone() throws Exception {
        prepare(SETUP, JAR_CONFIG, null);
        Files.writeString(plugin().resolve("config.yml"), Files.readString(plugin().resolve("config.yml")).replace("worlds: []", "worlds:\n- world_nether"));
        assertEquals(GameplayInstall.Kind.NOTHING, prepare(SETUP, JAR_CONFIG, "all").kind());
        assertFalse(config().getBoolean("snow.enabled"));
        assertEquals(List.of("world_nether"), config().getList("worlds"));
        assertTrue(state().pending("Winter"));
        assertNotNull(state().migrated("Winter"), "checked once");
    }
    @Test void givenInertInstallWithAConfigHistoryEntryThenItIsLeftAloneForGood() throws Exception {
        prepare(SETUP, JAR_CONFIG, null);
        Path history = dir.resolve("config-history.yml");
        Files.writeString(history, "next-id: 2\nentries:\n- id: 1\n  time: 1\n  actor: Admin\n  plugin: winter\n  file: config.yml\n  changes:\n  - path: snow.depth\n    before: 8\n    after: 9\n");
        assertTrue(GameplayInstall.historyMentions(history, "Winter"));
        assertFalse(GameplayInstall.historyMentions(history, "Rails"));
        assertFalse(GameplayInstall.historyMentions(dir.resolve("missing.yml"), "Winter"));
        var result = GameplayInstall.prepare("Winter", plugin(), jar(JAR_CONFIG), definition(SETUP, JAR_CONFIG), state(), "all", defaults(JAR_CONFIG),
                p -> GameplayInstall.historyMentions(history, p), "0.85.0");
        assertEquals(GameplayInstall.Kind.NOTHING, result.kind());
        assertFalse(config().getBoolean("snow.enabled"));
        // the check ran once: even without the history entry a later start does not switch it on
        assertEquals(GameplayInstall.Kind.NOTHING, prepare(SETUP, JAR_CONFIG, "all").kind());
        assertFalse(config().getBoolean("snow.enabled"));
    }
    @Test void givenAskThenAnInertInstallStaysOff() throws Exception {
        prepare(SETUP, JAR_CONFIG, null);
        assertEquals(GameplayInstall.Kind.NOTHING, prepare(SETUP, JAR_CONFIG, null).kind());
        assertFalse(config().getBoolean("snow.enabled"));
        assertNull(state().migrated("Winter"));
    }
    @Test void givenSkippedSetupThenTheMigrationLeavesItOff() throws Exception {
        prepare(SETUP, JAR_CONFIG, null);
        state().mark("Winter", SetupState.Status.SKIPPED);
        assertEquals(GameplayInstall.Kind.NOTHING, prepare(SETUP, JAR_CONFIG, "all").kind());
        assertFalse(config().getBoolean("snow.enabled"));
    }
    @Test void givenUpdateWithNewSwitchByDefaultThenItIsOnlyRecorded() throws Exception {
        String v2 = JAR_CONFIG + "storms:\n  enabled: true\n";
        Files.createDirectories(plugin());
        Files.writeString(plugin().resolve("config.yml"), "snow:\n  enabled: true\nworlds: [world]\n");
        prepare(SETUP, JAR_CONFIG, "all");
        assertEquals(GameplayInstall.Kind.NOTHING, prepare(SETUP_V2, v2, "all").kind());
        assertFalse(config().contains("storms.enabled"), "nothing written: the plugin reads the missing key as on");
        assertTrue(state().known("Winter").contains("config.yml:storms.enabled"));
        assertTrue(state().notice("Winter").isEmpty());
    }
    @Test void givenFreshInstallByDefaultThenEverythingIsOnAndDone() throws Exception {
        var result = prepare(SETUP, JAR_CONFIG, GameplayInstall.unattended(null, ""));
        assertEquals(GameplayInstall.Kind.UNATTENDED, result.kind());
        assertFalse(Files.exists(plugin().resolve("config.yml")), "jar defaults: the plugin writes its own config");
        assertEquals(SetupState.Status.DONE, state().status("Winter"));
        assertFalse(state().pending("Winter"));
    }
    @Test void givenExistingInstallThenUnattendedChangesNothing() throws Exception {
        Files.createDirectories(plugin());
        Files.writeString(plugin().resolve("config.yml"), "snow:\n  enabled: true\n");
        assertEquals(GameplayInstall.Kind.NOTHING, prepare(SETUP, JAR_CONFIG, "none").kind());
        assertTrue(config().getBoolean("snow.enabled"));
    }
    @Test void givenUnattendedPropertyThenItWinsOverTheConfigAndUnknownValuesAreIgnored() {
        assertEquals("all", GameplayInstall.unattended("ALL", "none"));
        assertEquals("none", GameplayInstall.unattended(null, " none "));
        assertEquals("recommended", GameplayInstall.unattended("", "recommended"));
        assertEquals("all", GameplayInstall.unattended(null, ""), "0.85.0: blank means everything on");
        assertNull(GameplayInstall.unattended(null, "ask"));
        assertNull(GameplayInstall.unattended("ASK", "all"));
        assertNull(GameplayInstall.unattended("everything", "all"), "a typo in the property must not fall back to something else");
        assertTrue(GameplayInstall.knownUnattended(" Ask "));
        assertTrue(GameplayInstall.knownUnattended(""));
        assertFalse(GameplayInstall.knownUnattended("everything"));
    }
    @Test void givenUpdateWithNewSwitchThenItIsWrittenOffOnceWithANotice() throws Exception {
        String v2 = JAR_CONFIG + "storms:\n  enabled: true\n";
        Files.createDirectories(plugin());
        Files.writeString(plugin().resolve("config.yml"), "snow:\n  enabled: true\nworlds: [world]\n");
        prepare(SETUP, JAR_CONFIG, null);                         // baseline on the existing server
        var result = prepare(SETUP_V2, v2, null);
        assertEquals(GameplayInstall.Kind.NEW_SWITCHES, result.kind());
        assertEquals(List.of("config.yml:storms.enabled"), result.paths());
        assertFalse(config().getBoolean("storms.enabled", true));
        assertTrue(config().getBoolean("snow.enabled"), "known switches stay as they are");
        assertEquals(List.of("config.yml:storms.enabled"), state().notice("Winter"));
        // the admin switches it on: the next start leaves it alone
        Files.writeString(plugin().resolve("config.yml"), Files.readString(plugin().resolve("config.yml")).replace("enabled: false", "enabled: true"));
        assertEquals(GameplayInstall.Kind.NOTHING, prepare(SETUP_V2, v2, null).kind());
        assertTrue(config().getBoolean("storms.enabled"));
    }
    @Test void givenNewSwitchAlreadyInTheConfigThenItIsOnlyRecorded() throws Exception {
        String v2 = JAR_CONFIG + "storms:\n  enabled: true\n";
        Files.createDirectories(plugin());
        Files.writeString(plugin().resolve("config.yml"), "snow:\n  enabled: true\nstorms:\n  enabled: true\n");
        prepare(SETUP, JAR_CONFIG, null);
        assertEquals(GameplayInstall.Kind.NOTHING, prepare(SETUP_V2, v2, null).kind());
        assertTrue(config().getBoolean("storms.enabled"));
        assertTrue(state().known("Winter").contains("config.yml:storms.enabled"));
        assertTrue(state().notice("Winter").isEmpty());
    }
    @Test void givenDamagedStateThenNothingIsWritten() throws Exception {
        Files.writeString(dir.resolve("setup-state.yml"), "plugins: [");
        assertEquals(GameplayInstall.Kind.NOTHING, prepare(SETUP, JAR_CONFIG, null).kind());
        assertFalse(Files.exists(plugin().resolve("config.yml")));
    }
    @Test void givenBrokenConfigThenTheWriteStopsWithoutTouchingIt() throws Exception {
        Files.createDirectories(plugin());
        Files.writeString(plugin().resolve("config.yml"), "snow: [");
        assertThrows(java.io.IOException.class, () -> GameplayInstall.write(plugin(), jar(JAR_CONFIG),
                Map.of(new SetupDefinition.Target("config.yml", "snow.enabled"), false), true));
        assertEquals("snow: [", Files.readString(plugin().resolve("config.yml")));
    }
}
