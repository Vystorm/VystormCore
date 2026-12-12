package Vystorm.vystorm_core.pack;

import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Which clients can load Core's pack (0.85.3). A client older than the pack's lowest format cannot read it (1.20.6: "No
 * key pack_format"), so Core does not offer it there instead of showing a download question and then an error. The
 * client's own version counts, not the server's: ViaVersion is asked first (with it the server sees every player in its
 * own version), then Paper's {@code Player#getProtocolVersion}, else the client has the server's version. Core-internal.
 */
final class PackClients {
    /** One Minecraft release step: its name and its resource-pack format. */
    record Client(String minecraft, int format) {}

    /** Client protocol number to release (version.json of the clients; names as in ViaVersion's list). */
    private static final NavigableMap<Integer, Client> BY_PROTOCOL = new TreeMap<>(Map.ofEntries(
            Map.entry(763, new Client("1.20.1", 15)), Map.entry(764, new Client("1.20.2", 18)),
            Map.entry(765, new Client("1.20.4", 22)), Map.entry(766, new Client("1.20.6", 32)),
            Map.entry(767, new Client("1.21.1", 34)), Map.entry(768, new Client("1.21.3", 42)),
            Map.entry(769, new Client("1.21.4", 46)), Map.entry(770, new Client("1.21.5", 55)),
            Map.entry(771, new Client("1.21.6", 63)), Map.entry(772, new Client("1.21.8", 64)),
            Map.entry(773, new Client("1.21.10", 69)), Map.entry(774, new Client("1.21.11", 75)),
            Map.entry(775, new Client("26.1", 84)), Map.entry(776, new Client("26.2", 88)),
            Map.entry(777, new Client("26.3", 97)), Map.entry(778, new Client("26.4", 104))));

    private PackClients() {}

    /** The player's client, or null when it is unknown or newer than this list (then the pack is offered as before). */
    static Client of(Player player) {
        int protocol = viaProtocol(player.getUniqueId());
        if (protocol <= 0) protocol = paperProtocol(player);
        if (protocol > 0) return ofProtocol(protocol);
        int server = ServerPackFormat.resourceMajor();
        return server > 0 ? new Client(serverVersion(), server) : null;
    }

    static Client ofProtocol(int protocol) {
        if (protocol > BY_PROTOCOL.lastKey()) return null; // a newer release or a snapshot (snapshots start at 2^30)
        return protocol < BY_PROTOCOL.firstKey() ? new Client("1.19.4 or older", 13) : BY_PROTOCOL.floorEntry(protocol).getValue();
    }

    /**
     * Whether a pack of {@code packFormat} .. {@code maxFormat} can be loaded by {@code client}. A pack-format up to 64
     * set by the admin writes the old {@code pack_format} key, which every client reads: no restriction then.
     */
    static boolean covers(Client client, int packFormat, int maxFormat) {
        return client == null || packFormat <= 64 || client.format() >= packFormat && client.format() <= maxFormat;
    }

    /** The admin's log line for a client version that gets no pack. */
    static String skippedLine(String player, Client client, int packFormat, int maxFormat) {
        return "[ResourcePacks] " + player + " plays with Minecraft " + client.minecraft() + " (pack format " + client.format()
                + "). Vystorm's resource pack needs " + oldest(packFormat) + " (formats " + packFormat + " to " + maxFormat
                + "), so it is not offered to players on that version: they get chest menus and chat forms instead of screens,"
                + " everything else works. Shown once per Minecraft version. (resource-pack.yml client-check: false offers it to everyone.)";
    }

    private static String oldest(int packFormat) {
        for (Client client : BY_PROTOCOL.values()) if (client.format() >= packFormat) return "Minecraft " + client.minecraft() + " or newer";
        return "a newer Minecraft";
    }

    /** Paper's client protocol; 0 where the server cannot tell (Spigot). */
    private static int paperProtocol(Player player) {
        try { return ((Number) player.getClass().getMethod("getProtocolVersion").invoke(player)).intValue(); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError unknown) { return 0; }
    }

    /** The real client protocol from ViaVersion's API ({@code Via.getAPI().getPlayerVersion(UUID)}); 0 without ViaVersion. */
    private static int viaProtocol(UUID player) {
        try {
            Plugin via = Bukkit.getPluginManager().getPlugin("ViaVersion");
            if (via == null || !via.isEnabled()) return 0;
            ClassLoader loader = via.getClass().getClassLoader();
            Object api = Class.forName("com.viaversion.viaversion.api.Via", true, loader).getMethod("getAPI").invoke(null);
            return ((Number) Class.forName("com.viaversion.viaversion.api.ViaAPI", true, loader)
                    .getMethod("getPlayerVersion", UUID.class).invoke(api, player)).intValue();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unknown) { return 0; }
    }

    private static String serverVersion() {
        try { return Bukkit.getBukkitVersion().split("-")[0]; }
        catch (RuntimeException | LinkageError unknown) { return "of this server"; }
    }
}
