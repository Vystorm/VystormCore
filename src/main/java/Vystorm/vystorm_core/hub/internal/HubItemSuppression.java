package Vystorm.vystorm_core.hub.internal;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Counted per-owner suppressions of the hub compass, keyed by player id. */
public final class HubItemSuppression {
    private static final HubItemSuppression INSTANCE = new HubItemSuppression();
    private final Map<UUID, Map<String, Integer>> holds = new java.util.concurrent.ConcurrentHashMap<>();   // Folia: players on many region threads
    private volatile Consumer<Player> sync = p -> {};

    public static HubItemSuppression get() {
        return INSTANCE;
    }

    /** Core installs the action that brings one player's compass in line with settings and suppressions. */
    void syncWith(Consumer<Player> sync) {
        this.sync = sync == null ? p -> {} : sync;
    }

    public void suppress(Plugin owner, Player player) {
        Objects.requireNonNull(owner, "owner");
        if (player == null) return;
        if (add(owner.getName(), player.getUniqueId())) sync.accept(player);
    }

    public void release(Plugin owner, Player player) {
        Objects.requireNonNull(owner, "owner");
        if (player == null) return;
        if (remove(owner.getName(), player.getUniqueId())) sync.accept(player);
    }

    public void releaseAll(Plugin owner) {
        Objects.requireNonNull(owner, "owner");
        for (UUID id : releaseOwner(owner.getName())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) sync.accept(p);
        }
    }

    public boolean suppressed(Player player) {
        return player != null && suppressed(player.getUniqueId());
    }

    // Pure bookkeeping below; unit-tested without a server.

    /** @return true when the player was not suppressed before. */
    synchronized boolean add(String owner, UUID player) {
        boolean first = !holds.containsKey(player);
        holds.computeIfAbsent(player, k -> new HashMap<>()).merge(owner, 1, Integer::sum);
        return first;
    }

    /** @return true when this release ended the last suppression of the player. */
    synchronized boolean remove(String owner, UUID player) {
        Map<String, Integer> byOwner = holds.get(player);
        if (byOwner == null || !byOwner.containsKey(owner)) return false;
        if (byOwner.merge(owner, -1, Integer::sum) <= 0) byOwner.remove(owner);
        if (!byOwner.isEmpty()) return false;
        holds.remove(player);
        return true;
    }

    /** @return the players that are free after the owner's holds ended. */
    synchronized java.util.List<UUID> releaseOwner(String owner) {
        java.util.List<UUID> freed = new java.util.ArrayList<>();
        for (Iterator<Map.Entry<UUID, Map<String, Integer>>> it = holds.entrySet().iterator(); it.hasNext(); ) {
            var entry = it.next();
            if (entry.getValue().remove(owner) != null && entry.getValue().isEmpty()) {
                it.remove();
                freed.add(entry.getKey());
            }
        }
        return freed;
    }

    synchronized boolean suppressed(UUID player) {
        return holds.containsKey(player);
    }

    /** Forgets a player who left; the next join starts without suppressions. */
    synchronized void forget(UUID player) {
        holds.remove(player);
    }

    synchronized void clear() {
        holds.clear();
    }
}
