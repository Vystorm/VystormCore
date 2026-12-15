package Vystorm.vystorm_core.display.internal;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core.display.DisplaySpec;
import Vystorm.vystorm_core.lifecycle.ProviderFailures;
import Vystorm.vystorm_core.main;
import Vystorm.vystorm_core.packet.internal.view.ViewPlatform;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/** Server-thread ownership and packet dispatch. A viewer can address only its own active IDs. */
public final class ItemDisplays {
    private static ItemDisplays instance;
    private static final StackWalker CALLERS = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
    private final Map<Player, Map<Integer, Plugin>> shown = new HashMap<>();
    private final ItemPackets packets;

    ItemDisplays(ItemPackets packets) { this.packets = packets; }
    public static ItemDisplays get() {
        if (instance == null) {
            ItemPackets adapter = null;
            if (ViewPlatform.check() == null) {
                try { adapter = new ItemPackets(); }
                catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
                    ProviderFailures.report("ClientDisplays", "Core", "item display probe", failure);
                }
            }
            instance = new ItemDisplays(adapter);
        }
        return instance;
    }
    public boolean supported() { return packets != null; }

    public static void start(Plugin core) {
        var stages = main.getApi().priority().stages();
        stages.handle(core, PlayerQuitEvent.class, EventStage.OBSERVE, e -> { if (instance != null) instance.clear(e.getPlayer()); });
        stages.handle(core, PlayerChangedWorldEvent.class, EventStage.OBSERVE, e -> { if (instance != null) instance.clear(e.getPlayer()); });
    }
    public static void releaseOwner(Plugin owner) { if (instance != null) instance.release(owner); }
    public static void shutdown() {
        if (instance == null) return;
        List.copyOf(instance.shown.keySet()).forEach(instance::clear);
        instance = null;
    }

    public int spawn(Player viewer, Location at, ItemStack item, DisplaySpec spec) {
        if (!supported()) return -1;
        Plugin owner = CALLERS.walk(frames -> frames.map(StackWalker.StackFrame::getDeclaringClass)
                .filter(type -> type.getClassLoader() != ItemDisplays.class.getClassLoader())
                .map(type -> {
                    try { return JavaPlugin.getProvidingPlugin(type); }
                    catch (IllegalArgumentException ignored) { return null; }
                }).filter(java.util.Objects::nonNull).findFirst().orElse(null));
        if (owner == null) throw new IllegalStateException("Use spawn(owner, viewer, at, item, spec) outside a plugin call");
        return spawn(owner, viewer, at, item, spec);
    }
    public synchronized int spawn(Plugin owner, Player viewer, Location at, ItemStack item, DisplaySpec spec) {
        if (!supported() || !owner.isEnabled() || !viewer.isOnline() || at.getWorld() != viewer.getWorld()) return -1;
        try {
            int id = packets.spawn(viewer, at, item, spec);
            shown.computeIfAbsent(viewer, unused -> new HashMap<>()).put(id, owner);
            return id;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            ProviderFailures.report("ClientDisplays", owner.getName(), "spawn", failure);
            return -1;
        }
    }
    public void move(Player viewer, int id, Location at) {
        if (!shown.containsKey(viewer) || !shown.get(viewer).containsKey(id) || viewer.getWorld() != at.getWorld()) return;
        try { packets.move(viewer, id, at); }
        catch (ReflectiveOperationException | RuntimeException failure) { failed("move", failure); }
    }
    public void item(Player viewer, int id, ItemStack item) {
        if (!shown.containsKey(viewer) || !shown.get(viewer).containsKey(id)) return;
        try { packets.item(viewer, id, item); }
        catch (ReflectiveOperationException | RuntimeException failure) { failed("item", failure); }
    }
    public synchronized void remove(Player viewer, int... ids) {
        var owned = shown.get(viewer);
        if (owned == null) return;
        int[] batch = Arrays.stream(ids).distinct().filter(owned::containsKey).toArray();
        if (batch.length == 0) return;
        try { packets.remove(viewer, batch); }
        catch (ReflectiveOperationException | RuntimeException failure) { failed("remove", failure); }
        for (int id : batch) owned.remove(id);
        if (owned.isEmpty()) shown.remove(viewer);
    }
    public synchronized void removeAll(Plugin owner, Player viewer) {
        var owned = shown.get(viewer);
        if (owned != null) remove(viewer, owned.entrySet().stream().filter(e -> e.getValue() == owner)
                .mapToInt(Map.Entry::getKey).toArray());
    }
    synchronized void release(Plugin owner) { List.copyOf(shown.keySet()).forEach(viewer -> removeAll(owner, viewer)); }
    synchronized void clear(Player viewer) {
        var owned = shown.get(viewer);
        if (owned != null) remove(viewer, owned.keySet().stream().mapToInt(Integer::intValue).toArray());
    }
    private static void failed(String operation, Exception failure) {
        ProviderFailures.report("ClientDisplays", "Core", operation, failure);
    }
}
