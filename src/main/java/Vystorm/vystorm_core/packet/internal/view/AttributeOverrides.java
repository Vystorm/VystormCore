package Vystorm.vystorm_core.packet.internal.view;

import Vystorm.vystorm_core.lifecycle.ProviderFailures;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Server-thread writes publish immutable per-viewer snapshots for the outgoing packet tap. */
final class AttributeOverrides {
    private record Entry(Plugin owner, Attribute attribute, Object snapshot) {}
    private record Viewer(Player player, int entity, Map<Object, Entry> entries) {}
    private final Map<UUID, Viewer> viewers = new ConcurrentHashMap<>();
    private final AttributePackets packets;
    private final Consumer<Player> attach, release;
    private final BiConsumer<Player, Object> send;

    AttributeOverrides(AttributePackets packets, Consumer<Player> attach, Consumer<Player> release, BiConsumer<Player, Object> send) {
        this.packets = packets;
        this.attach = attach;
        this.release = release;
        this.send = send;
    }

    boolean active(UUID id) { return viewers.containsKey(id); }

    void set(Plugin owner, Player p, Attribute attribute, double value) {
        if (!owner.isEnabled() || !p.isOnline()) return;
        if (!Double.isFinite(value)) throw new IllegalArgumentException("Expected a finite attribute value");
        UUID id = p.getUniqueId();
        Viewer previous = viewers.get(id);
        try {
            Object real = packets.real(p, attribute);
            if (real == null) return;
            Object key = packets.key(packets.entries(real).getFirst());
            Object replacement = packets.snapshot(key, value);
            Object update = packets.packet(p.getEntityId(), List.of(replacement));
            var entries = previous == null ? new HashMap<Object, Entry>() : new HashMap<>(previous.entries);
            entries.put(key, new Entry(owner, attribute, replacement));
            viewers.put(id, new Viewer(p, p.getEntityId(), Map.copyOf(entries)));
            if (previous == null) attach.accept(p);
            send.accept(p, update);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            if (previous == null) {
                viewers.remove(id);
                release.accept(p);
            } else viewers.put(id, previous);
            ProviderFailures.report("ClientAttributes", owner.getName(), "set", failure);
        }
    }

    Object rewrite(UUID id, Object packet) {
        if (!packets.type.isInstance(packet)) return packet;
        Viewer viewer = viewers.get(id);
        if (viewer == null || packets.entity(packet) != viewer.entity) return packet;
        List<?> entries = packets.entries(packet);
        ArrayList<Object> copy = null;
        for (int i = 0; i < entries.size(); i++) {
            Object entry = entries.get(i);
            Entry override = viewer.entries.get(packets.key(entry));
            if (override == null || entry == override.snapshot) continue;
            if (copy == null) copy = new ArrayList<>(entries);
            copy.set(i, override.snapshot);
        }
        try { return copy == null ? packet : packets.packet(viewer.entity, copy); }
        catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    void clear(Player p, Attribute attribute) {
        Viewer viewer = viewers.get(p.getUniqueId());
        if (viewer == null) return;
        var entries = new HashMap<>(viewer.entries);
        if (!entries.values().removeIf(entry -> Objects.equals(attribute, entry.attribute))) return;
        if (entries.isEmpty()) viewers.remove(p.getUniqueId());
        else viewers.put(p.getUniqueId(), new Viewer(p, viewer.entity, Map.copyOf(entries)));
        try {
            if (p.isOnline()) {
                Object real = packets.real(p, attribute);
                if (real != null) send.accept(p, real);
            }
        } catch (ReflectiveOperationException | RuntimeException failure) {
            ProviderFailures.report("ClientAttributes", p.getName(), "restore", failure);
        } finally {
            if (entries.isEmpty()) release.accept(p);
        }
    }

    void resend(Player p) {
        Viewer viewer = viewers.get(p.getUniqueId());
        if (viewer == null) return;
        try {
            send.accept(p, packets.packet(viewer.entity, viewer.entries.values().stream().map(Entry::snapshot).toList()));
        } catch (ReflectiveOperationException | RuntimeException failure) {
            ProviderFailures.report("ClientAttributes", p.getName(), "resend", failure);
        }
    }

    void clearAll(Plugin owner) {
        for (Viewer v : List.copyOf(viewers.values())) for (Entry entry : v.entries.values())
            if (entry.owner == owner) clear(v.player, entry.attribute);
    }

    void drop(Player p, boolean restore) {
        Viewer v = viewers.get(p.getUniqueId());
        if (v == null) return;
        if (restore) for (Entry entry : v.entries.values()) clear(p, entry.attribute);
        else {
            viewers.remove(p.getUniqueId());
            release.accept(p);
        }
    }

    void shutdown() {
        for (Viewer v : List.copyOf(viewers.values())) drop(v.player, true);
    }
}
