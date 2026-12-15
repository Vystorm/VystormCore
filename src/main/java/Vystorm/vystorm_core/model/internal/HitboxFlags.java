package Vystorm.vystorm_core.model.internal;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

/**
 * Sends one player the shared flags of a mob with or without the invisible bit, so a player without Core's pack sees
 * the vanilla mob under a model while everyone else sees it invisible. Reflection on the Mojang-mapped server (Paper
 * 1.20.5+); elsewhere {@link #available()} is false and the mob stays invisible for everyone. Server thread only.
 */
public final class HitboxFlags {
    private static volatile HitboxFlags instance;
    private static volatile boolean failed;

    private final Constructor<?> setData;
    private final Method dataValue, send, playerHandle;
    private final Field connection;
    private final Object flags;

    private HitboxFlags() throws ReflectiveOperationException {
        Field field = nms("world.entity.Entity").getDeclaredField("DATA_SHARED_FLAGS_ID");
        field.setAccessible(true);
        flags = field.get(null);
        dataValue = nms("network.syncher.SynchedEntityData$DataValue").getMethod("create", nms("network.syncher.EntityDataAccessor"), Object.class);
        setData = nms("network.protocol.game.ClientboundSetEntityDataPacket").getConstructor(int.class, List.class);
        send = nms("server.network.ServerCommonPacketListenerImpl").getMethod("send", nms("network.protocol.Packet"));
        connection = nms("server.level.ServerPlayer").getField("connection");
        playerHandle = Vystorm.vystorm_core.compat.internal.RawHandles.method(Class.forName("org.bukkit.craftbukkit.entity.CraftPlayer"));   // Folia: packets from any thread
    }

    /** The adapter, or null where this server does not fit (logged once by the caller). */
    public static HitboxFlags get() {
        if (failed) return null;
        HitboxFlags current = instance;
        if (current != null) return current;
        synchronized (HitboxFlags.class) {
            if (instance == null && !failed) {
                try { instance = new HitboxFlags(); }
                catch (ReflectiveOperationException | RuntimeException | LinkageError unsupported) { failed = true; }
            }
            return instance;
        }
    }

    public static boolean available() { return get() != null; }

    /** Sends the mob's flags to the player, invisible or not. */
    public void send(Player player, LivingEntity mob, boolean invisible) throws ReflectiveOperationException {
        byte value = 0;
        if (mob.getFireTicks() > 0) value |= 0x01;
        if (mob.isGlowing()) value |= 0x40;
        if (invisible) value |= 0x20;
        Object packet = setData.newInstance(mob.getEntityId(), List.of(dataValue.invoke(null, flags, value)));
        send.invoke(connection.get(playerHandle.invoke(player)), packet);
    }

    private static Class<?> nms(String name) throws ClassNotFoundException { return Class.forName("net.minecraft." + name); }
}
