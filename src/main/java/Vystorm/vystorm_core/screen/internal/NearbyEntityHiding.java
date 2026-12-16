package Vystorm.vystorm_core.screen.internal;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/**
 * 0.88.1: entities around a player who looks at a PINNED screen are hidden from that player only (the server and every
 * other player keep seeing them). Name tags of players and named mobs, see-through text displays and glowing outlines
 * are drawn through walls, so they lay over the screen; anything inside the room around the eye stands in front of
 * the panel. Hidden through {@link Player#hideEntity}, which also covers entities that come back into range or spawn
 * later (the session sweeps again while it is open); {@link #showAll} gives every one back when the screen closes.
 * Core's own screen entities (tag {@code vystorm_core:screen}), the player's vehicle and passengers are never touched.
 */
final class NearbyEntityHiding {
    /** Everything this near the eye is hidden (the room is 7 blocks wide, the panel 1 block away). */
    static final double NEAR = 4.5;
    /** Name tags and see-through texts are drawn up to 64 blocks away (vanilla name tag distance). */
    static final double FAR = 64;
    /** Sweeps while a screen is open, in follow ticks (one per server tick). */
    static final int SWEEP_TICKS = 10;

    private final Plugin core;
    private final NamespacedKey screenTag;
    private final Map<UUID, Entity> hidden = new LinkedHashMap<>();
    private int ticks;

    NearbyEntityHiding(Plugin core, NamespacedKey screenTag) {
        this.core = core;
        this.screenTag = screenTag;
    }

    /** True when an entity of this description is hidden from the viewer. */
    static boolean hides(double distance, boolean labelled) {
        if (!(distance >= 0)) return false;
        if (distance <= NEAR) return true;
        return labelled && distance <= FAR;
    }

    /** Counts a follow tick; true every {@link #SWEEP_TICKS}. */
    boolean due() { return ++ticks % SWEEP_TICKS == 0; }

    int count() { return hidden.size(); }

    /** Hides what lies around {@code eye} from {@code viewer}. Player's thread. */
    void sweep(Player viewer, Location eye) {
        if (viewer == null || eye == null || eye.getWorld() == null || !viewer.isOnline()) return;
        if (!eye.getWorld().equals(viewer.getWorld())) return;
        java.util.Collection<Entity> around;
        try { around = viewer.getNearbyEntities(FAR, FAR, FAR); }
        catch (RuntimeException | LinkageError unavailable) { return; }
        if (around == null) return;
        Entity vehicle = viewer.getVehicle();
        for (Entity e : around) {
            try {
                if (e == null || e == viewer || hidden.containsKey(e.getUniqueId()) || own(e, viewer, vehicle)) continue;
                double distance = e.getLocation().distance(eye);
                if (!hides(distance, labelled(e))) continue;
                if (!viewer.canSee(e)) continue;   // hidden already (another plugin, vanish): not ours to show later
                viewer.hideEntity(core, e);
                hidden.put(e.getUniqueId(), e);
            } catch (RuntimeException | LinkageError skipped) { }
        }
    }

    /** Takes over the entities {@code before} hid (a screen replacing another one); {@code before} is empty afterwards. */
    void adopt(NearbyEntityHiding before) {
        if (before == null || before == this) return;
        hidden.putAll(before.hidden);
        before.hidden.clear();
    }

    /** Shows every entity this screen hid. Safe to call more than once. */
    void showAll(Player viewer) {
        if (hidden.isEmpty()) return;
        var all = java.util.List.copyOf(hidden.values());
        hidden.clear();
        if (viewer == null || !viewer.isOnline()) return;
        for (Entity e : all) {
            try { viewer.showEntity(core, e); } catch (RuntimeException | LinkageError gone) { }
        }
    }

    private boolean own(Entity e, Player viewer, Entity vehicle) {
        if (vehicle != null && e.getUniqueId().equals(vehicle.getUniqueId())) return true;
        if (viewer.getPassengers().contains(e)) return true;
        return e.getPersistentDataContainer().has(screenTag, PersistentDataType.BYTE);
    }

    /** Draws something over walls: a player (name tag), a named entity, a text display or a glowing outline. */
    static boolean labelled(Entity e) {
        if (e instanceof Player || e instanceof TextDisplay) return true;
        if (e.isGlowing()) return true;
        return e.getCustomName() != null;
    }
}
