package Vystorm.vystorm_core._uiMethods.settings;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.lang.Localization;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** T-794 (0.88.3): Core's setup asks the server name ({@code branding.name}) first and saves it live. */
class CoreSetupServerNameTest {
    private static final SetupDefinition.Target BRANDING = new SetupDefinition.Target("config.yml", "branding.name");
    @TempDir Path dir;
    org.mockito.MockedStatic<org.bukkit.Bukkit> bukkit;

    @BeforeEach void up() { bukkit = mockStatic(org.bukkit.Bukkit.class); bukkit.when(org.bukkit.Bukkit::isPrimaryThread).thenReturn(true); }
    @AfterEach void down() { bukkit.close(); Localization.get().setBrand(null); }

    private static SetupDefinition core() throws Exception { return SetupDefinition.fromResources(Path.of("src/main/resources")); }
    private static SetupDefinition.Question name() throws Exception { return core().questions().getFirst(); }

    @Test void givenCoreSetup_whenRead_thenServerNameIsTheFirstTextQuestionOnBrandingName() throws Exception {
        SetupDefinition.Question q = name();
        assertEquals(FirstRunSetup.SERVER_NAME, q.id());
        assertEquals(SetupDefinition.Type.TEXT, q.type());
        assertEquals(BRANDING, q.target());
        assertNull(q.recommended(), "a name has no recommendation");
        assertEquals(32, q.maxLength(), "the same limit as Localization keeps");
        for (String code : List.of("en", "de", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el")) assertTrue(q.text().containsKey(code), code);
        assertNotEquals(q.text().get("en"), q.text().get("de"));
    }

    @Test void givenTypedNames_whenNormalised_thenTrimmedOneLineAndLimited() throws Exception {
        SetupDefinition.Question q = name();
        assertEquals("Craftia", q.typed("   Craftia \t"));
        assertEquals("Ice Land", q.typed("Ice\r\nLand"));
        assertEquals("", q.typed("   "), "blank keeps the current name");
        assertEquals("", q.typed(null));
        assertEquals("x".repeat(32), q.typed("x".repeat(32)));
        assertNull(q.typed("x".repeat(33)), "too long is refused, not cut");
    }

    @Test void givenAnswers_whenChanges_thenOnlyANonBlankNameIsWritten() throws Exception {
        SetupDefinition setup = core();
        assertEquals("Craftia", setup.changes(Map.of("server-name", "  Craftia  ")).get(BRANDING));
        assertFalse(setup.changes(Map.of("server-name", "   ")).containsKey(BRANDING));
        assertFalse(setup.changes(Map.of("server-name", "y".repeat(40))).containsKey(BRANDING));
        assertFalse(setup.recommended().containsKey(BRANDING), "Recommended alone never renames the server");
    }

    @Test void givenRecommendedPath_thenOnlyCoreAsksTheNameAnyway() throws Exception {
        SetupDefinition setup = core();
        assertEquals(List.of(FirstRunSetup.SERVER_NAME), FirstRunSetup.askedAnyway(true, setup).stream().map(SetupDefinition.Question::id).toList());
        assertTrue(FirstRunSetup.askedAnyway(false, setup).isEmpty());
    }

    @Test void givenTextMax_whenParsed_thenOutOfRangeIsRefused() {
        String head = "{\"version\":1,\"questions\":[{\"id\":\"n\",\"text\":{\"en\":\"N\"},\"type\":\"text\",\"target\":\"config.yml:n\",\"max\":";
        java.util.function.Function<SetupDefinition.Target, Object> defaults = t -> "x";
        for (String bad : List.of("0", "257", "2.5", "\"a\"")) {
            assertThrows(SetupDefinition.Invalid.class, () -> SetupDefinition.parse(head + bad + "}]}", defaults, p -> false), bad);
        }
        assertDoesNotThrow(() -> assertEquals(5, SetupDefinition.parse(head + "5}]}", defaults, p -> false).questions().getFirst().maxLength()));
        assertDoesNotThrow(() -> assertEquals(SetupDefinition.TEXT_LIMIT,
                SetupDefinition.parse(head.replace(",\"max\":", "") + "}]}", defaults, p -> false).questions().getFirst().maxLength()));
    }

    @Test void givenAName_whenSavedThroughTheConfigEditor_thenFileKeepsCommentsAndBrandAppliesAtOnce() throws Exception {
        String jar = Files.readString(Path.of("src/main/resources/config.yml"));
        Files.writeString(dir.resolve("config.yml"), jar);
        Plugin owner = mock(Plugin.class);
        when(owner.getName()).thenReturn("vystorm_core");
        when(owner.getDataFolder()).thenReturn(dir.toFile());
        when(owner.getDescription()).thenReturn(new org.bukkit.plugin.PluginDescriptionFile("vystorm_core", "1.0", "x.Main"));
        when(owner.getLogger()).thenReturn(Logger.getLogger("t"));
        when(owner.isEnabled()).thenReturn(true);
        when(owner.getResource(any())).thenAnswer(i -> "config.yml".equals(i.getArgument(0)) ? new ByteArrayInputStream(jar.getBytes(StandardCharsets.UTF_8)) : null);
        YamlConfiguration live = new YamlConfiguration();
        live.loadFromString(jar);
        when(owner.getConfig()).thenReturn(live);
        var registry = new SettingsRegistry(mock(Plugin.class), () -> null, p -> {});
        var service = new ConfigEditorService(() -> mock(Plugin.class), () -> registry, () -> null, new ConfigEditorService.Permissions() {
            @Override public void add(String node, String description, String parent) {}
            @Override public void remove(String node, String parent) {}
        });
        // the same as Core's own reload: the language service reads the saved file again
        service.register(owner, "config.yml", () -> Localization.get().configure(YamlConfiguration.loadConfiguration(dir.resolve("config.yml").toFile())));
        Player admin = mock(Player.class);
        when(admin.getName()).thenReturn("admin");
        when(admin.hasPermission(any(String.class))).thenReturn(true);

        assertEquals("Vystorm", service.value(owner, "config.yml", "branding.name"), "the step shows the current name");
        Map<SetupDefinition.Target, Object> changes = core().changes(Map.of("server-name", "  Craftia "));
        assertTrue(service.applyBatch(admin, "vystorm_core", changes));

        String saved = Files.readString(dir.resolve("config.yml"));
        assertEquals("Craftia", YamlConfiguration.loadConfiguration(dir.resolve("config.yml").toFile()).getString("branding.name"));
        assertTrue(saved.contains("# The name your players see instead of \"Vystorm\""), "comments stay");
        assertEquals("Craftia", Localization.get().brand(), "applied without a restart");
    }
}
