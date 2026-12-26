package Vystorm.vystorm_core.config;

import static org.junit.jupiter.api.Assertions.*;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ShortConfigTest {
    @TempDir Path folder;

    private static String full() throws Exception {
        try (InputStream in = ShortConfigTest.class.getClassLoader().getResourceAsStream("config.yml")) {
            assertNotNull(in, "Core's config.yml");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static YamlConfiguration yaml(String text) throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().parseComments(true);
        yaml.loadFromString(text);
        return yaml;
    }

    /** Like JavaPlugin.reloadConfig: the file's values with the jar defaults behind them. */
    private static YamlConfiguration live(String fileText) throws Exception {
        YamlConfiguration live = yaml(fileText);
        live.setDefaults(yaml(full()));
        return live;
    }

    @Test void givenNewInstall_whenShortTextBuilt_thenOnlyTheCommonSectionsWithHeaderAndComments() throws Exception {
        String text = ShortConfig.shortText(full(), ShortConfig.CORE_SECTIONS, ShortConfig.CORE_HEADER);
        YamlConfiguration parsed = yaml(text);
        assertEquals(Set.copyOf(ShortConfig.CORE_SECTIONS), parsed.getKeys(false));
        assertTrue(text.startsWith("# Vystorm Core - config.yml (short version)"), text);
        assertTrue(text.contains("/vadmin config"));
        assertTrue(text.contains(ShortConfig.REFERENCE_FILE));
        assertTrue(text.contains("Shared MySQL/MariaDB database"), "section comments are kept");
        assertTrue(text.lines().count() < 160, "short: " + text.lines().count() + " lines");
        YamlConfiguration defaults = yaml(full());
        for (String path : parsed.getKeys(true))
            if (!parsed.isConfigurationSection(path)) assertEquals(defaults.get(path), parsed.get(path), path);
    }

    @Test void givenMissingSection_whenBukkitDefaultsOnly_thenTheSectionHasNoKeysButFillGivesThemAll() throws Exception {
        String shortText = ShortConfig.shortText(full(), ShortConfig.CORE_SECTIONS, ShortConfig.CORE_HEADER);
        YamlConfiguration plain = live(shortText);
        var section = plain.getConfigurationSection("menu-bridge");
        assertNotNull(section, "Bukkit creates an empty section when only the defaults have it");
        assertTrue(section.getKeys(false).isEmpty(), "...whose getKeys does not see the default keys");

        YamlConfiguration live = live(shortText);
        Set<String> filled = ShortConfig.fill(live, live.getDefaults());
        assertTrue(filled.contains("menu-bridge") && filled.contains("web") && filled.contains("event-order"));
        assertFalse(filled.contains("language"), "a section in the file is not filled");
        assertTrue(live.getConfigurationSection("menu-bridge").getKeys(false).contains("always-chest"));
        assertEquals(yaml(full()).getStringList("menu-bridge.always-chest"), live.getStringList("menu-bridge.always-chest"));
        assertTrue(live.getConfigurationSection("web").getKeys(false).contains("enabled"));
        assertTrue(live.getConfigurationSection("pickers.world.max-area").getKeys(false).contains("volume"));
        assertEquals("own", live.getString("models.backend"));
        assertEquals(List.of(), live.getStringList("event-order.plugins"));
    }

    @Test void givenFilledSections_whenSaving_thenUnchangedOnesStayOutAndAChangedOneIsWrittenWhole() throws Exception {
        String shortText = ShortConfig.shortText(full(), ShortConfig.CORE_SECTIONS, ShortConfig.CORE_HEADER);
        YamlConfiguration live = live(shortText);
        Set<String> filled = ShortConfig.fill(live, live.getDefaults());

        YamlConfiguration untouched = yaml(ShortConfig.saveText(live, live.getDefaults(), filled));
        assertEquals(Set.copyOf(ShortConfig.CORE_SECTIONS), untouched.getKeys(false));

        live.set("screens.off", List.of("VystormWorlds"));
        live.set("branding.name", "MyServer");
        String saved = ShortConfig.saveText(live, live.getDefaults(), filled);
        YamlConfiguration disk = yaml(saved);
        assertEquals(List.of("VystormWorlds"), disk.getStringList("screens.off"));
        assertTrue(disk.getBoolean("screens.hide-hud"), "the whole changed section is written");
        assertEquals("MyServer", disk.getString("branding.name"));
        assertFalse(disk.contains("web"), "unchanged sections stay out");
        assertTrue(saved.startsWith("# Vystorm Core"), "the header stays");
        assertTrue(saved.contains("Master switch"), "the written section carries its comments");
    }

    @Test void givenExistingFullFile_whenSaved_thenKeysLikeOffStayTheirOwnName() throws Exception {
        YamlConfiguration live = live(full());
        live.set("screens.off", List.of("VystormWorlds"));
        String saved = ShortConfig.saveText(live, live.getDefaults(), ShortConfig.fill(live, live.getDefaults()));
        YamlConfiguration disk = yaml(saved);
        assertEquals(List.of("VystormWorlds"), disk.getStringList("screens.off"));
        assertFalse(disk.contains("screens.false"), "the key off must not turn into 'false': " + saved.lines().filter(l -> l.contains("false':")).toList());
    }

    @Test void givenOldFileWithUnquotedOff_whenRepaired_thenTheListIsReadAsScreensOff() throws Exception {
        YamlConfiguration live = live(full().replace("  \"off\": []", "  off:\n  - VystormWorlds"));
        assertTrue(live.contains("screens.false", true), "Bukkit reads an unquoted off as false");
        assertTrue(ShortConfig.repairBooleanKeys(live));
        assertEquals(List.of("VystormWorlds"), live.getStringList("screens.off"));
        assertFalse(live.contains("screens.false", true));
        assertFalse(ShortConfig.repairBooleanKeys(live), "nothing left to repair");
    }

    @Test void givenShortFile_whenWritingFull_thenEveryDefaultIsAddedAndValuesStay() throws Exception {
        Path file = folder.resolve("config.yml");
        Files.writeString(file, ShortConfig.shortText(full(), ShortConfig.CORE_SECTIONS, ShortConfig.CORE_HEADER)
                .replace("name: \"Vystorm\"", "name: \"MyServer\""));
        var result = ShortConfig.writeFull(file, full());
        assertNull(result.problem());
        assertTrue(result.added() > 100, "added " + result.added());
        assertNotNull(result.backup());
        YamlConfiguration disk = yaml(Files.readString(file));
        YamlConfiguration defaults = yaml(full());
        assertEquals(defaults.getKeys(true), disk.getKeys(true));
        assertEquals("MyServer", disk.getString("branding.name"));
        assertTrue(Files.readString(file).contains("Menu bridge (0.90.0"), "comments of the added sections");
        assertEquals(0, ShortConfig.writeFull(file, full()).added(), "second run: nothing to add");
    }

    @Test void givenBrokenFile_whenWritingFull_thenItIsRefusedAndUnchanged() throws Exception {
        Path file = folder.resolve("config.yml");
        Files.writeString(file, "language:\n  default: [auto\n");
        var result = ShortConfig.writeFull(file, full());
        assertNotNull(result.problem());
        assertEquals("language:\n  default: [auto\n", Files.readString(file));
    }

    @Test void givenFullText_whenReference_thenTheFirstLineSaysEditsDoNothing() throws Exception {
        String reference = ShortConfig.referenceText(full());
        assertTrue(reference.lines().findFirst().orElseThrow().contains("edits in this file do nothing"));
        assertEquals(yaml(full()).getKeys(true), yaml(reference).getKeys(true));
    }

    @Test void givenPaths_whenMergeable_thenShortOrPresentTopLevelOnly() {
        Set<String> sections = Set.of("language");
        assertTrue(ShortConfig.mergeable(sections, Set.of(), "language.force"));
        assertTrue(ShortConfig.mergeable(sections, Set.of("web"), "web.port"));
        assertFalse(ShortConfig.mergeable(sections, Set.of("web"), "screens.enabled"));
    }
}
