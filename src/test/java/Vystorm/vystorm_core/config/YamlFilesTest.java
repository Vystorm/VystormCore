package Vystorm.vystorm_core.config;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 0.91.0: the strict YAML checks that 19 plugins carried as their own copy, once in Core ({@code api.data().yaml()}). */
class YamlFilesTest {
    static final String BROKEN = "channels:\n  global:\n    format: x\n  staff\n    permission: chat.staff\n";

    @TempDir Path dir;
    private final YamlFilesInterface yaml = mock(Vystorm.vystorm_core._coreMethods.dataStorage.DataStorageInterface.class, CALLS_REAL_METHODS).yaml();
    private final List<String> logged = new ArrayList<>();

    private Logger logger() {
        Logger log = Logger.getAnonymousLogger();
        log.setUseParentHandlers(false);
        log.addHandler(new Handler() {
            @Override public void publish(LogRecord record) { logged.add(record.getLevel() + " " + record.getMessage()); }
            @Override public void flush() {}
            @Override public void close() {}
        });
        return log;
    }

    private File write(String name, String text) throws Exception {
        Path file = dir.resolve(name);
        Files.writeString(file, text, StandardCharsets.UTF_8);
        return file.toFile();
    }

    @Test void givenFiles_whenAskedForTheProblem_thenLineAndColumnOrNull() throws Exception {
        String problem = yaml.problem(write("broken.yml", BROKEN));
        assertNotNull(problem);
        assertTrue(problem.matches("line \\d+, column \\d+: .+"), problem);
        assertNull(yaml.problem(write("ok.yml", "a: 1\n")));
        assertNull(yaml.problem(dir.resolve("missing.yml").toFile()));
        assertNotNull(yaml.problemInText(BROKEN));
        assertNull(yaml.problemInText("a: [1, 2]\n"));
    }

    @Test void givenFiles_whenLoadingStrictly_thenErrorsThrowWithThePositionAndMissingIsEmpty() throws Exception {
        var error = assertThrows(InvalidConfigurationException.class, () -> yaml.loadStrict(write("broken.yml", BROKEN)));
        assertTrue(error.getMessage().startsWith("line "), error.getMessage());
        YamlConfiguration ok = yaml.loadStrict(write("ok.yml", "# kept\na: 1\n"));
        assertEquals(1, ok.getInt("a"));
        assertEquals(List.of("kept"), ok.getComments("a").stream().map(String::strip).toList());
        assertTrue(yaml.loadStrict(dir.resolve("missing.yml").toFile()).getKeys(true).isEmpty());
    }

    @Test void givenABrokenFile_whenBackedUp_thenOneTimestampedCopyIsKeptAndLogged() throws Exception {
        File broken = write("data.yml", BROKEN);
        File copy = yaml.backupBroken(broken, logger());
        assertNotNull(copy);
        assertTrue(copy.getName().matches("data\\.yml\\.broken-\\d{8}-\\d{6}"), copy.getName());
        assertEquals(BROKEN, Files.readString(copy.toPath()));
        assertEquals(BROKEN, Files.readString(broken.toPath()), "the original stays");
        assertTrue(logged.stream().anyMatch(l -> l.startsWith("SEVERE") && l.contains(copy.getName())), logged.toString());
        assertEquals(copy, yaml.backupBroken(broken, logger()), "the same content is not copied twice");
        try (var files = Files.list(dir)) { assertEquals(2, files.count()); }
        assertNull(yaml.backupBroken(write("ok.yml", "a: 1\n"), logger()), "a valid file needs no copy");
        assertNull(yaml.backupBroken(dir.resolve("missing.yml").toFile(), logger()));
    }

    @Test void givenABrokenDataFile_whenLoaded_thenItIsCopiedAsideAndAnEmptyConfigComesBack() throws Exception {
        File broken = write("data.yml", BROKEN);
        YamlConfiguration loaded = yaml.loadData(broken, logger());
        assertTrue(loaded.getKeys(true).isEmpty());
        try (var files = Files.list(dir)) { assertTrue(files.anyMatch(f -> f.getFileName().toString().startsWith("data.yml.broken-"))); }
        assertEquals(2, yaml.loadData(write("ok.yml", "a: 2\n"), logger()).getInt("a"));
        assertNotNull(yaml.loadData(dir.resolve("missing.yml").toFile(), logger()));
    }

    @Test void givenABrokenConfig_whenReloadingOrSavingSafely_thenNothingIsReadOrWritten() throws Exception {
        write("config.yml", BROKEN);
        JavaPlugin plugin = mock(JavaPlugin.class);
        when(plugin.getDataFolder()).thenReturn(dir.toFile());
        when(plugin.getLogger()).thenReturn(logger());
        String problem = yaml.safeReload(plugin);
        assertNotNull(problem);
        verify(plugin, never()).reloadConfig();
        assertFalse(yaml.safeSave(plugin));
        verify(plugin, never()).saveConfig();
        assertEquals(BROKEN, Files.readString(dir.resolve("config.yml")));
        assertTrue(logged.stream().anyMatch(l -> l.startsWith("SEVERE") && l.contains("config.yml")), logged.toString());

        write("config.yml", "a: 1\n");
        assertNull(yaml.safeReload(plugin));
        verify(plugin).reloadConfig();
        assertTrue(yaml.safeSave(plugin));
        verify(plugin).saveConfig();
    }

    @Test void givenLastGoodCopy_whenTheConfigBreaks_thenTheLastGoodSettingsAreLoaded() throws Exception {
        write("config.yml", "mode: fast\n");
        JavaPlugin plugin = mock(JavaPlugin.class);
        YamlConfiguration live = new YamlConfiguration();
        when(plugin.getDataFolder()).thenReturn(dir.toFile());
        when(plugin.getLogger()).thenReturn(logger());
        when(plugin.getConfig()).thenReturn(live);
        assertNull(yaml.safeReload(plugin, true));
        assertTrue(Files.exists(dir.resolve("config.last-good.yml")));
        write("config.yml", BROKEN);
        assertNotNull(yaml.safeReload(plugin, true));
        assertEquals("fast", live.getString("mode"), "the last good copy is in use");
        assertEquals(BROKEN, Files.readString(dir.resolve("config.yml")), "the broken file stays for the admin");
        assertEquals("mode: fast\n", Files.readString(dir.resolve("config.last-good.yml")), "a broken file never becomes the last good copy");
    }

    @Test void givenTheCapability_whenAsked_thenItExists() {
        assertTrue(Vystorm.vystorm_core.CoreApi.has(Vystorm.vystorm_core.CoreApi.Capability.YAML_FILES));
    }
}
