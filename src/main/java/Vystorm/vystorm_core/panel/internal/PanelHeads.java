package Vystorm.vystorm_core.panel.internal;

import Vystorm.vystorm_core.knownplayers.KnownPlayer;
import Vystorm.vystorm_core.knownplayers.KnownPlayers;
import Vystorm.vystorm_core.screen.internal.ScreenHeads;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * Panel block {@code panel-head} (0.74.0): what a player head of a panel ({@code Ui.head}) draws on a Vystorm Screen.
 * The skin the server already has: the online player's profile first, then Core's known players (a player who joined
 * once); otherwise the plain head item (the client's default face). Never asks the network. Server thread. Core-internal.
 */
final class PanelHeads {
    private PanelHeads() { }

    static Object head(String playerId, String name) {
        return head(playerId, name, PanelHeads::onlineSkin, PanelHeads::knownSkin);
    }

    /** Pure rule: online skin, then the cached one; null skins fall through to the plain head. */
    static Object head(String playerId, String name, Function<UUID, String> online, Function<UUID, String> known) {
        UUID id;
        try { id = UUID.fromString(playerId); } catch (RuntimeException notAnId) { return Material.PLAYER_HEAD; }
        for (Function<UUID, String> source : java.util.List.of(online, known)) {
            String skin;
            try { skin = source.apply(id); } catch (RuntimeException | LinkageError unavailable) { skin = null; }
            ScreenHeads.Head head = skin == null ? null : ScreenHeads.skin(id, name, skin);
            if (head != null) return head;
        }
        return Material.PLAYER_HEAD;
    }

    private static String onlineSkin(UUID id) {
        Player online = Bukkit.getPlayer(id);
        if (online == null) return null;
        org.bukkit.profile.PlayerProfile profile = Vystorm.vystorm_core.compat.PlatformCompat.getPlayerProfile(online);
        java.net.URL url = profile == null || profile.getTextures() == null ? null : profile.getTextures().getSkin();
        return url == null ? null : url.toString();
    }

    private static String knownSkin(UUID id) {
        if (!KnownPlayers.enabled()) return null;
        Optional<KnownPlayer> known = KnownPlayers.get(id);
        return known.flatMap(KnownPlayer::skinUrl).orElse(null);
    }
}
