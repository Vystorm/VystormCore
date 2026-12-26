package Vystorm.vystorm_core._coreMethods.playerHandler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.main;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DefaultPlayerHandlerTest {
    @Test
    void givenPlayerNotLoaded_whenSettingAccessed_thenLoadedLazilyAndSavedOnUnload(@TempDir Path folder) throws Exception {
        Files.createDirectories(folder.resolve("playerData"));
        Files.writeString(folder.resolve("playerData/defaultSettings.yml"), "language: de\n");
        Plugin core = mock(Plugin.class);
        when(core.getDataFolder()).thenReturn(folder.toFile());
        UUID id = UUID.randomUUID();
        try (var mainMock = mockStatic(main.class)) {
            mainMock.when(main::getPlugin).thenReturn(core);
            DefaultPlayerHandler handler = new DefaultPlayerHandler();
            assertFalse(handler.isLoaded(id));
            assertEquals("de", handler.getSetting(id, "language"));
            handler.setSetting(id, "language", "en");
            handler.unloadPlayer(id);
            assertFalse(handler.isLoaded(id));
            assertTrue(Files.readString(folder.resolve("playerData/" + id + "/settings.yml")).contains("language: en"));
            handler.unloadPlayer(id); // nicht geladen: kein Fehler
            try (var files = Files.list(folder.resolve("playerData/" + id))) {
                assertTrue(files.noneMatch(path -> path.toString().endsWith(".tmp")));
            }
        }
    }

    @Test
    void givenDataEntrySavedAtQuit_whenPlayerRejoins_thenEntryReadable(@TempDir Path folder) throws Exception {
        Plugin core = mock(Plugin.class);
        when(core.getDataFolder()).thenReturn(folder.toFile());
        Files.createDirectories(folder.resolve("playerData"));
        Files.writeString(folder.resolve("playerData/defaultSettings.yml"), "language: de\n");
        UUID id = UUID.randomUUID();
        try (var mainMock = mockStatic(main.class)) {
            mainMock.when(main::getPlugin).thenReturn(core);
            DefaultPlayerHandler handler = new DefaultPlayerHandler();
            handler.loadPlayer(id);
            var entry = new Vystorm.vystorm_core._coreMethods.dataStorage.dataType.YmlEntry("stats", folder);
            entry.setEntry("kills", "7");
            handler.savePlayerDataEntry(id, "quests", entry);
            handler.unloadPlayer(id);
            assertFalse(handler.isLoaded(id));
            handler.loadPlayer(id);
            var again = handler.getPlayerDataEntry(id, "quests");
            assertNotNull(again, "entry written at quit is loaded at join");
            assertEquals("7", again.getEntry("kills"));
            assertEquals("stats", again.getName());
        }
    }

    @Test
    void givenEntryWriteFails_whenPlayerQuits_thenDataStaysInMemoryForTheRejoin(@TempDir Path folder) throws Exception {
        Plugin core = mock(Plugin.class);
        when(core.getDataFolder()).thenReturn(folder.toFile());
        Files.createDirectories(folder.resolve("playerData"));
        Files.writeString(folder.resolve("playerData/defaultSettings.yml"), "language: de\n");
        UUID id = UUID.randomUUID();
        try (var mainMock = mockStatic(main.class)) {
            mainMock.when(main::getPlugin).thenReturn(core);
            DefaultPlayerHandler handler = new DefaultPlayerHandler();
            handler.loadPlayer(id);
            // a non-empty directory where the entry file belongs: the write fails like on a full disk
            Files.createDirectories(folder.resolve("playerData/" + id + "/dataEntries/stats/blocked"));
            var entry = new Vystorm.vystorm_core._coreMethods.dataStorage.dataType.YmlEntry("stats", folder);
            entry.setEntry("kills", "9");
            handler.savePlayerDataEntry(id, "stats", entry);
            assertThrows(java.io.IOException.class, () -> handler.unloadPlayer(id));
            handler.loadPlayer(id);
            assertEquals("9", handler.getPlayerDataEntry(id, "stats").getEntry("kills"), "unsaved data is not dropped");
        }
    }
}
