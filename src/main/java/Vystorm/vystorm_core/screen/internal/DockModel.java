package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core.screen.DockSide;
import Vystorm.vystorm_core.screen.DockTile;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Registered dock tiles and every player's pins (since 0.82.0), without any Bukkit call so it is tested directly. Pins
 * are read from and written to a {@link Store} (the player's Core settings) on every change. Server thread only.
 *
 * @param <R> what the runtime keeps per tile (owner and render callback)
 */
public final class DockModel<R> {
    /** Persistent text per player. */
    public interface Store {
        String load(UUID player);
        void save(UUID player, String text);
    }

    public record Tile<R>(String key, String owner, DockTile tile, R extra) {}

    /** Folia (0.88.0): copy-on-write, read without a lock by every player's thread; changed only under {@code this}. */
    private volatile Map<String, Tile<R>> tiles = Map.of();
    private final Map<UUID, DockPins> players = new java.util.concurrent.ConcurrentHashMap<>();   // Folia: players on many region threads
    private final Store store;
    private volatile long revision;

    public DockModel(Store store) { this.store = store; }

    public static String key(String owner, String id) {
        if (id.indexOf(':') >= 0) return id.toLowerCase(Locale.ROOT);
        return owner.toLowerCase(Locale.ROOT) + ":" + id;
    }

    public long revision() { return revision; }

    public synchronized String register(String owner, DockTile tile, R extra) {
        String key = key(owner, tile.id());
        Tile<R> old = tiles.get(key);
        if (old != null && !old.owner().equalsIgnoreCase(owner)) throw new IllegalStateException("Dock tile " + key + " belongs to " + old.owner());
        Map<String, Tile<R>> next = new LinkedHashMap<>(tiles);
        next.put(key, new Tile<>(key, owner, tile, extra));
        tiles = java.util.Collections.unmodifiableMap(next);
        revision++;
        return key;
    }

    public synchronized boolean unregister(String owner, String id) {
        String key = key(owner, id);
        Tile<R> tile = tiles.get(key);
        if (tile == null || !tile.owner().equalsIgnoreCase(owner)) return false;
        Map<String, Tile<R>> next = new LinkedHashMap<>(tiles);
        next.remove(key);
        tiles = java.util.Collections.unmodifiableMap(next);
        revision++;
        return true;
    }

    /** Removes all tiles of a disabled plugin. */
    public synchronized void removeAll(String owner) {
        Map<String, Tile<R>> next = new LinkedHashMap<>(tiles);
        if (next.values().removeIf(t -> t.owner().equalsIgnoreCase(owner))) {
            tiles = java.util.Collections.unmodifiableMap(next);
            revision++;
        }
    }

    public Tile<R> tile(String key) { return tiles.get(key); }

    public List<Tile<R>> tiles() { return List.copyOf(tiles.values()); }

    public boolean empty() { return tiles.isEmpty(); }

    /** Tiles that show the pin control in this hub tab ({@code owner:tab}). */
    public List<Tile<R>> linked(String hubTab) {
        List<Tile<R>> out = new ArrayList<>();
        if (hubTab == null) return out;
        for (Tile<R> t : tiles.values()) {
            String tab = t.tile().hubTab();
            if (tab != null && key(t.owner(), tab).equals(hubTab)) out.add(t);
        }
        return out;
    }

    private DockPins pins(UUID player) {
        return players.computeIfAbsent(player, id -> {
            String text;
            try { text = store.load(id); } catch (RuntimeException failure) { text = null; }
            return DockPins.parse(text);
        });
    }

    private void save(UUID player) {
        DockPins pins = players.get(player);
        if (pins != null) store.save(player, pins.encode());
    }

    public boolean pinned(UUID player, String key) {
        Tile<R> t = tiles.get(key);
        return pins(player).pinned(key, t != null && t.tile().pinnedByDefault());
    }

    public void pin(UUID player, String key) {
        Tile<R> t = tiles.get(key);
        DockSide side = pins(player).side(key, t == null ? DockSide.RIGHT : t.tile().side());
        pins(player).pin(key, side);
        save(player);
    }

    public void unpin(UUID player, String key) {
        Tile<R> t = tiles.get(key);
        pins(player).unpin(key, t != null && t.tile().pinnedByDefault());
        save(player);
    }

    /** Pins when not pinned, removes otherwise; returns the new state. */
    public boolean toggle(UUID player, String key) {
        if (pinned(player, key)) { unpin(player, key); return false; }
        pin(player, key);
        return true;
    }

    public DockSide side(UUID player, String key) {
        Tile<R> t = tiles.get(key);
        return pins(player).side(key, t == null ? DockSide.RIGHT : t.tile().side());
    }

    /** Moves a tile to the other side (pinning it there); returns the new side. */
    public DockSide flip(UUID player, String key) {
        DockSide next = side(player, key) == DockSide.RIGHT ? DockSide.LEFT : DockSide.RIGHT;
        pins(player).pin(key, next);
        save(player);
        return next;
    }

    /** Shown tiles per side in order: explicit pins first, then tiles pinned by default in registration order. */
    public Map<DockSide, List<Tile<R>>> order(UUID player) {
        DockPins pins = pins(player);
        Map<DockSide, List<Tile<R>>> out = new EnumMap<>(DockSide.class);
        for (DockSide side : DockSide.values()) out.put(side, new ArrayList<>());
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (DockPins.Pin pin : pins.pins()) {
            Tile<R> t = tiles.get(pin.key());
            if (t != null && seen.add(pin.key())) out.get(pin.side()).add(t);
        }
        for (Tile<R> t : tiles.values()) {
            if (seen.contains(t.key()) || !t.tile().pinnedByDefault() || pins.removed(t.key())) continue;
            out.get(t.tile().side()).add(t);
        }
        return out;
    }

    public void forget(UUID player) { players.remove(player); }
}
