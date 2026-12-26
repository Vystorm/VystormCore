package Vystorm.vystorm_core._coreMethods.playerHandler;

import Vystorm.vystorm_core._parsersDebuggerEtc.debugger.DebugMessages;

import Vystorm.vystorm_core._coreMethods.dataStorage.dataType.DataEntry;
import Vystorm.vystorm_core._coreMethods.playerHandler.playerData.PlayerData;
import Vystorm.vystorm_core._coreMethods.playerHandler.standardSettings.Settings;
import Vystorm.vystorm_core._coreMethods.playerHandler.standardSettings.SettingsData;
import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFiles;
import Vystorm.vystorm_core.main;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.List;
import java.util.UUID;

/**
 * Spielerdaten des Legacy-Layers. Daten werden beim Join geladen und beim Quit bzw. im Core-{@code onDisable}
 * gespeichert. Zugriffe auf Spieler, deren Daten (z. B. nach einem Reload) noch nicht geladen sind, laden sie nach,
 * statt mit einer NullPointerException abzubrechen.
 */
public class DefaultPlayerHandler implements PlayerHandlerInterface {
Map<UUID, PlayerData> playerDataMap = new ConcurrentHashMap<>();
Map<Plugin, Settings> defaultSettings = new ConcurrentHashMap<>();
Map<Plugin, SettingsData> defaultDataMaps = new ConcurrentHashMap<>();
/** Players whose quit save failed: their data stays in memory and is used again at the next join (review fix). */
private final java.util.Set<UUID> unsaved = ConcurrentHashMap.newKeySet();
/** Which data entry type is stored in which file of {@code dataEntries/} (the type is not part of the file name). */
static final String ENTRY_INDEX = ".types.yml";

private PlayerData data(UUID playerUUID) {
     PlayerData data = playerDataMap.get(playerUUID);
     if (data != null) return data;
     loadPlayer(playerUUID);
     return playerDataMap.get(playerUUID);
}

@Override
@SuppressWarnings("deprecation")
public String getSetting(UUID playerUUID, String setting) {
     return data(playerUUID).settings.getString(setting);
}

@Override
@SuppressWarnings("deprecation")
public void setSetting(UUID playerUUID, String setting, String value) {
     data(playerUUID).settings.set(setting, value);
}

@Override
public DataEntry getPlayerDataEntry(UUID playerUUID, String Type) {
     return data(playerUUID).dataEntries.get(Type);
}

@Override
public void savePlayerDataEntry(UUID playerUUID, String Type, DataEntry entry) {
     data(playerUUID).dataEntries.put(Type, entry);
}

@Override
public String[] getPlayerData(UUID playerUUID, String Type) {
     return data(playerUUID).temporary.get(Type);
}

@Override
public void setPlayerData(UUID playerUUID, String Type, String[] data) {
     data(playerUUID).temporary.put(Type, data);
}

/** Ob Daten für den Spieler geladen sind. */
public boolean isLoaded(UUID playerUUID) { return playerDataMap.containsKey(playerUUID); }

@Override
public void loadPlayer(UUID playerUUID) {
     if (unsaved.remove(playerUUID) && playerDataMap.containsKey(playerUUID)) {
          DebugMessages.mid("[DefaultPlayerHandler] Using player data kept after a failed save; uuid=" + playerUUID);
          return;
     }
     DebugMessages.low("[DefaultPlayerHandler] Loading player data; uuid=" + playerUUID);
     PlayerData data = new PlayerData();
     Plugin plugin = main.getPlugin();
     try {
          Path playerFolder = plugin.getDataFolder().toPath().resolve("playerData").resolve(playerUUID.toString());
          Files.createDirectories(playerFolder.resolve("dataEntries"));
          Path settingsFile = playerFolder.resolve("settings.yml");
          if (!Files.exists(settingsFile)) {
              Path defaults = plugin.getDataFolder().toPath().resolve("playerData/defaultSettings.yml");
              if (!Files.exists(defaults)) {
                  main.getApi().ressource().load(new ArrayList<>(List.of("playerData/defaultSettings.yml")), plugin);
              }
              // Player settings have their own lifecycle; do not register a stale copy with saveAll().
              if (Files.exists(defaults)) Files.copy(defaults, settingsFile);
          }
          if (Files.exists(settingsFile)) data.settings.load(settingsFile.toFile());
	  defaultSettings.values().forEach(settings -> {
	       settings.autoAddSettings(data.settings);
	  });
          loadEntries(playerFolder.resolve("dataEntries"), data);
     } catch (Exception e) {
	  DebugMessages.high("[DefaultPlayerHandler] Player data IO failed; uuid=" + playerUUID + "; failure=" + e.getClass().getSimpleName());
          throw new RuntimeException(e);
     }
     playerDataMap.put(playerUUID, data);
     DebugMessages.mid("[DefaultPlayerHandler] Player data loaded; uuid=" + playerUUID);
}

/**
 * Speichert Einstellungen und Daten-Einträge atomar und entlädt den Spieler. Nicht geladene Spieler werden ignoriert.
 * Scheitert ein einzelner Eintrag, werden die übrigen trotzdem gespeichert; danach wird der erste Fehler geworfen.
 */
@Override
public void unloadPlayer(UUID playerUUID) throws IOException {
     PlayerData data = playerDataMap.get(playerUUID);
     if (data == null) return;
     Path folder = main.getPlugin().getDataFolder().toPath().resolve("playerData").resolve(playerUUID.toString());
     IOException first = null;
     try {
          AtomicFiles.write(folder.resolve("settings.yml"), data.settings);
     } catch (IOException e) {
          DebugMessages.high("[DefaultPlayerHandler] Player settings IO failed; uuid=" + playerUUID, e);
          first = e;
     }
     org.bukkit.configuration.file.YamlConfiguration types = entryIndex();
     for (Map.Entry<String, DataEntry> typed : new HashMap<>(data.dataEntries).entrySet()) {
          DataEntry dataEntry = typed.getValue();
          if (dataEntry == null || dataEntry.getEntry() == null) continue;
          try {
               AtomicFiles.write(folder.resolve("dataEntries").resolve(dataEntry.getName()), dataEntry.getEntry());
               if (typed.getKey() != null && validEntryName(dataEntry.getName())) types.set(dataEntry.getName(), typed.getKey());
          } catch (IOException | RuntimeException e) {
               DebugMessages.high("[DefaultPlayerHandler] Player data IO failed; uuid=" + playerUUID + "; entry=" + dataEntry.getName(), e);
               if (first == null) first = e instanceof IOException io ? io : new IOException(e);
          }
     }
     if (!types.getKeys(false).isEmpty()) {
          try {
               AtomicFiles.write(folder.resolve("dataEntries").resolve(ENTRY_INDEX), types);
          } catch (IOException e) {
               DebugMessages.high("[DefaultPlayerHandler] Player data IO failed; uuid=" + playerUUID + "; entry index", e);
               if (first == null) first = e;
          }
     }
     if (first != null) {
          // review fix: a failed write (full disk) keeps the data for the next join or the next save instead of dropping it
          unsaved.add(playerUUID);
          throw first;
     }
     playerDataMap.remove(playerUUID);
     unsaved.remove(playerUUID);
     DebugMessages.mid("[DefaultPlayerHandler] Player data saved and unloaded; uuid=" + playerUUID);
}

/** Loads the data entries written at quit, under the type they were saved with (file name for older saves). */
private static void loadEntries(Path folder, PlayerData data) throws IOException {
     if (!Files.isDirectory(folder)) return;
     Path index = folder.resolve(ENTRY_INDEX);
     org.bukkit.configuration.file.YamlConfiguration types = entryIndex();
     if (Files.isRegularFile(index)) {
          try { types.load(index.toFile()); }
          catch (org.bukkit.configuration.InvalidConfigurationException e) {
               DebugMessages.high("[DefaultPlayerHandler] Data entry index unreadable; file names are used as types: " + index);
          }
     }
     try (var files = Files.list(folder)) {
          for (Path file : (Iterable<Path>) files::iterator) {
               String name = file.getFileName().toString();
               if (!Files.isRegularFile(file) || name.equals(ENTRY_INDEX) || name.endsWith(".tmp") || !validEntryName(name)) continue;
               Vystorm.vystorm_core._coreMethods.dataStorage.dataType.YmlEntry entry =
                       new Vystorm.vystorm_core._coreMethods.dataStorage.dataType.YmlEntry(name, folder);
               entry.setEntry(org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file.toFile()));
               data.dataEntries.put(types.getString(name, name), entry);
          }
     }
}

/** The type index; file names may contain dots, so keys are split at '/' (never part of a file name). */
private static org.bukkit.configuration.file.YamlConfiguration entryIndex() {
     org.bukkit.configuration.file.YamlConfiguration types = new org.bukkit.configuration.file.YamlConfiguration();
     types.options().pathSeparator('/');
     return types;
}

/** A plain file name (no folders, not the index). */
private static boolean validEntryName(String name) {
     return name != null && !name.isBlank() && !name.equals(ENTRY_INDEX) && !name.contains("/") && !name.contains("\\")
             && !name.equals(".") && !name.equals("..");
}

@Override
@SuppressWarnings("deprecation")
public void addStandardSettings(Plugin plugin, Settings settings) {
     defaultSettings.put(plugin, settings);
     DebugMessages.mid("[DefaultPlayerHandler] Default settings registered for " + plugin.getName());
}

@Override
public void addStandardData(Plugin plugin, SettingsData settingsData) {
     defaultDataMaps.put(plugin, settingsData);
     DebugMessages.mid("[DefaultPlayerHandler] Default data registered for " + plugin.getName());

}
}
