package Vystorm.vystorm_core.model.internal;

import Vystorm.vystorm_core.item.look.Looks;
import Vystorm.vystorm_core.model.ModelRuntime;
import Vystorm.vystorm_core.model.ModelVisibility;
import Vystorm.vystorm_core.pack.ResourcePacks;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** The server side of {@link ModelRuntime}. Server thread only. */
public final class BukkitModelHost implements ModelRuntime.Host {
    private static final Method BODY_YAW = find();

    private static Method find() {
        try { return LivingEntity.class.getMethod("getBodyYaw"); }
        catch (NoSuchMethodException | LinkageError older) { return null; }
    }

    @Override public float bodyYaw(LivingEntity hitbox) {
        if (BODY_YAW != null) {
            try { return ((Number) BODY_YAW.invoke(hitbox)).floatValue(); }
            catch (ReflectiveOperationException | RuntimeException | LinkageError fallback) { /* head yaw below */ }
        }
        return hitbox.getLocation().getYaw();
    }

    @Override public double horizontalSpeed(LivingEntity hitbox) {
        Vector v = hitbox.getVelocity();
        return Math.sqrt(v.getX() * v.getX() + v.getZ() * v.getZ());
    }

    @Override public double nearestViewer(LivingEntity hitbox) {
        Location at = hitbox.getLocation();
        double best = Double.MAX_VALUE;
        for (Player player : hitbox.getWorld().getPlayers()) best = Math.min(best, player.getLocation().distanceSquared(at));
        return best == Double.MAX_VALUE ? best : Math.sqrt(best);
    }

    @Override public double viewDistance(LivingEntity hitbox) { return Bukkit.getViewDistance() * 16.0; }

    @Override public boolean valid(LivingEntity hitbox) { return hitbox.isValid() && !hitbox.isDead(); }

    @Override public Map<Player, ModelVisibility> viewers(LivingEntity hitbox) {
        Location at = hitbox.getLocation();
        double range = viewDistance(hitbox);
        double limit = range * range;
        Map<Player, ModelVisibility> out = new LinkedHashMap<>();
        Looks.Mode mode = Looks.mode();
        for (Player player : hitbox.getWorld().getPlayers())
            if (player.getLocation().distanceSquared(at) <= limit) out.put(player, ModelVisibility.forViewer(ResourcePacks.usesFallback(player) ? Vystorm.vystorm_core.pack.PackState.NOT_SENT : ResourcePacks.state(player), mode));
        return out;
    }
}
