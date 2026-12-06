package Vystorm.vystorm_core.display.internal;

import Vystorm.vystorm_core.display.DisplaySpec;
import Vystorm.vystorm_core.packet.internal.view.ViewNms;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** Packet-only item displays on Mojang-mapped 26.2 and 26.3. All members resolved before advertising support. */
final class ItemPackets {
    private final ViewNms connection = ViewNms.load();
    private final Class<?> vec = nms("world.phys.Vec3"), type = nms("world.entity.EntityType");
    private final Object zero = vec.getField("ZERO").get(null);
    private final Object itemDisplay = nms("world.entity.EntityTypes").getField("ITEM_DISPLAY").get(null);
    private final Method nextId = nms("server.level.ServerLevel").getMethod("getNextEntityId");
    private final Constructor<?> add = game("AddEntity").getConstructor(int.class, UUID.class, double.class,
            double.class, double.class, float.class, float.class, type, int.class, vec, double.class);
    private final Constructor<?> metadata = game("SetEntityData").getConstructor(int.class, List.class);
    private final Constructor<?> destroy = game("RemoveEntities").getConstructor(int[].class);
    private final Class<?> movement = nms("world.entity.PositionMoveRotation");
    private final Constructor<?> rotation = movement.getConstructor(vec, vec, float.class, float.class);
    private final Constructor<?> position = vec.getConstructor(double.class, double.class, double.class);
    private final Constructor<?> teleport = game("TeleportEntity").getConstructor(int.class, movement, Set.class, boolean.class);
    private final Object stack = field("Display$ItemDisplay", "DATA_ITEM_STACK_ID"), scale = field("Display", "DATA_SCALE_ID"),
            brightness = field("Display", "DATA_BRIGHTNESS_OVERRIDE_ID"), billboard = field("Display", "DATA_BILLBOARD_RENDER_CONSTRAINTS_ID");
    private final Method value = nms("network.syncher.SynchedEntityData$DataValue").getMethod("create",
            nms("network.syncher.EntityDataAccessor"), Object.class);
    private final Method copy = Class.forName("org.bukkit.craftbukkit.inventory.CraftItemStack").getMethod("asNMSCopy", ItemStack.class);

    ItemPackets() throws ReflectiveOperationException {}
    private static Class<?> nms(String name) throws ClassNotFoundException { return Class.forName("net.minecraft." + name); }
    private static Class<?> game(String name) throws ClassNotFoundException { return nms("network.protocol.game.Clientbound" + name + "Packet"); }
    private static Object field(String type, String key) throws ReflectiveOperationException {
        var field = nms("world.entity." + type).getDeclaredField(key);
        field.setAccessible(true);
        return field.get(null);
    }

    int spawn(Player viewer, Location at, ItemStack item, DisplaySpec spec) throws ReflectiveOperationException {
        int id = (int)nextId.invoke(connection.level(at.getWorld()));
        int light = spec.brightnessOrMinus1();
        byte mode = switch (spec.billboard()) {
            case "vertical" -> 1;
            case "horizontal" -> 2;
            case "center" -> 3;
            default -> 0;
        };
        var data = metadata.newInstance(id, List.of(value.invoke(null, stack, copy.invoke(null, item)),
                value.invoke(null, scale, new org.joml.Vector3f(spec.scale())), value.invoke(null, billboard, mode),
                value.invoke(null, brightness, light == -1 ? -1 : (light << 20) | (light << 4))));
        var spawn = add.newInstance(id, UUID.randomUUID(), at.getX(), at.getY(), at.getZ(), at.getPitch(),
                spec.yaw(), itemDisplay, 0, zero, (double)spec.yaw());
        connection.send(viewer, spawn);
        try { connection.send(viewer, data); }
        catch (RuntimeException failure) { remove(viewer, id); throw failure; }
        return id;
    }

    void item(Player viewer, int id, ItemStack item) throws ReflectiveOperationException {
        connection.send(viewer, metadata.newInstance(id, List.of(value.invoke(null, stack, copy.invoke(null, item)))));
    }
    void move(Player viewer, int id, Location at) throws ReflectiveOperationException {
        var pos = position.newInstance(at.getX(), at.getY(), at.getZ());
        var change = rotation.newInstance(pos, zero, at.getYaw(), at.getPitch());
        connection.send(viewer, teleport.newInstance(id, change, Set.of(), false));
    }
    void remove(Player viewer, int... ids) throws ReflectiveOperationException {
        connection.send(viewer, destroy.newInstance((Object)ids));
    }
}
