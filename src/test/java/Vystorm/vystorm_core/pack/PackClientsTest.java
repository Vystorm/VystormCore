package Vystorm.vystorm_core.pack;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.main;
import com.viaversion.viaversion.api.Via;
import com.viaversion.viaversion.api.ViaAPI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/** 0.85.3 (T-512): the pack (formats 88 and newer) is not offered to clients that cannot load it, e.g. Minecraft 1.20.6. */
class PackClientsTest {
    private static final ResourcePacks.Settings SETTINGS =
            new ResourcePacks.Settings(true, true, false, "p", ResourcePacks.DEFAULT_PACK_FORMAT, "", true, "0.0.0.0", 8165, "pack.example.net");
    private final List<String> log = new ArrayList<>();
    private final PluginManager plugins = mock(PluginManager.class);
    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<main> core;

    @BeforeEach void setUp() {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord record) { log.add(record.getMessage()); }
            @Override public void flush() {}
            @Override public void close() {}
        });
        Plugin plugin = mock(Plugin.class);
        when(plugin.namespace()).thenReturn("vystorm_core");
        when(plugin.getConfig()).thenReturn(new org.bukkit.configuration.file.YamlConfiguration());
        when(plugin.getLogger()).thenReturn(logger);
        when(plugin.isEnabled()).thenReturn(true);
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getPluginManager).thenReturn(plugins);
        core = mockStatic(main.class);
        core.when(main::getPlugin).thenReturn(plugin);
        ResourcePacks.configureForTest(SETTINGS);
    }

    @AfterEach void tearDown() {
        Via.api = null;
        core.close();
        bukkit.close();
        ResourcePacks.shutdown();
    }

    private static Player player(String name, int protocol) {
        Player player = mock(Player.class);
        when(player.getPersistentDataContainer()).thenReturn(mock(org.bukkit.persistence.PersistentDataContainer.class));
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getName()).thenReturn(name);
        when(player.getProtocolVersion()).thenReturn(protocol);
        return player;
    }

    private void publish(Player... online) throws Exception {
        bukkit.when(Bukkit::getOnlinePlayers).thenAnswer(i -> List.of(online));
        AssetRegistry registry = new AssetRegistry();
        registry.register(mock(Plugin.class), "m", List.of("ns"), Map.of("assets/ns/a.json", "{}".getBytes(StandardCharsets.UTF_8)), 1);
        ResourcePacks.publish(PackBuilder.build(registry.modules(), SETTINGS.packFormat(), "x"), 1);
    }

    private static void offered(Player player, boolean yes) {
        verify(player, yes ? times(1) : never()).addResourcePack(any(UUID.class), anyString(), any(byte[].class), anyString(), anyBoolean());
    }

    @Test void givenOldAndNewClients_whenThePackIsSent_thenOnlyThoseThatCanLoadItAreAsked() throws Exception {
        Player old = player("Old", 766), older = player("Older", 766), mid = player("Mid", 775),
                p262 = player("A", 776), p263 = player("B", 777), p264 = player("C", 778), later = player("Later", 779);
        publish(old, older, mid, p262, p263, p264, later);
        for (Player no : List.of(old, older, mid)) {
            offered(no, false);
            assertEquals(PackState.NOT_SENT, ResourcePacks.state(no));
        }
        for (Player yes : List.of(p262, p263, p264, later)) offered(yes, true);
        List<String> lines = log.stream().filter(l -> l.contains("is not offered")).toList();
        assertEquals(2, lines.size(), () -> "one line per version: " + log);
        assertTrue(lines.getFirst().contains("Old plays with Minecraft 1.20.6 (pack format 32)"), lines.getFirst());
        assertTrue(lines.getFirst().contains("Minecraft 26.2 or newer"), lines.getFirst());
    }

    @Test void givenAnOldClient_whenAPluginAsksForThePack_thenItLearnsAtOnceThatThereIsNone() throws Exception {
        Player old = player("Old", 766);
        publish(old);
        assertEquals(PackState.FAILED, ResourcePacks.ensurePack(old).toCompletableFuture().getNow(null));
        offered(old, false);
    }

    @Test void givenViaVersion_whenThePackIsSent_thenTheRealClientVersionCounts() throws Exception {
        // with ViaVersion the server itself sees every client in its own version
        Player newOnOldServer = player("New", 766), oldOnNewServer = player("Old", 778);
        ViaAPI<?> api = mock(ViaAPI.class);
        when(api.getPlayerVersion(newOnOldServer.getUniqueId())).thenReturn(777);
        when(api.getPlayerVersion(oldOnNewServer.getUniqueId())).thenReturn(766);
        Via.api = api;
        Plugin via = mock(ViaPlugin.class);
        when(via.isEnabled()).thenReturn(true);
        when(plugins.getPlugin("ViaVersion")).thenReturn(via);
        publish(newOnOldServer, oldOnNewServer);
        offered(newOnOldServer, true);
        offered(oldOnNewServer, false);
    }

    /** Its class loader finds the stand-in API like ViaVersion's own plugin class does. */
    interface ViaPlugin extends Plugin {}

    @Test void givenAnUnknownClientVersion_whenThePackIsSent_thenTheServerVersionDecides() throws Exception {
        Player spigot = player("Spigot", 0);
        publish(spigot);
        offered(spigot, true); // no server version readable here either: offered as before
        try (var format = mockStatic(ServerPackFormat.class)) {
            format.when(ServerPackFormat::resourceMajor).thenReturn(32);
            bukkit.when(Bukkit::getBukkitVersion).thenReturn("1.20.6-R0.1-SNAPSHOT");
            assertEquals(new PackClients.Client("1.20.6", 32), PackClients.of(spigot));
            format.when(ServerPackFormat::resourceMajor).thenReturn(88);
            assertTrue(PackClients.covers(PackClients.of(spigot), 88, 104));
        }
    }

    @Test void givenTheCheckSwitchedOff_whenThePackIsSent_thenEveryoneIsAskedAsBefore() throws Exception {
        ResourcePacks.clientCheckForTest(false);
        Player old = player("Old", 766);
        publish(old);
        offered(old, true);
    }

    @Test void givenPackRanges_whenCompared_thenOnlyTheRangeLimits() {
        assertFalse(PackClients.covers(PackClients.ofProtocol(766), 88, 104));
        assertTrue(PackClients.covers(PackClients.ofProtocol(774), 75, 104), "an admin who lowers pack-format reaches older clients");
        assertTrue(PackClients.covers(PackClients.ofProtocol(766), 32, 104), "pack_format 32 is readable for every client");
        assertNull(PackClients.ofProtocol(0x40000000 + 300), "a snapshot client is not judged");
        assertEquals("1.19.4 or older", PackClients.ofProtocol(340).minecraft());
    }
}
