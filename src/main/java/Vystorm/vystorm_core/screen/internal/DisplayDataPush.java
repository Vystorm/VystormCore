package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core.compat.internal.RawHandles;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.List;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

/**
 * 0.88.2: writes the current entity data of screen displays to their viewer at once, instead of waiting for the
 * entity tracker later in the tick (see {@link ScreenEntities#hide}). Sends the same values the tracker sends anyway,
 * so a duplicate is harmless. Mojang-mapped servers (Paper, Purpur, Folia 1.20.5+) only; elsewhere the constructor
 * throws and the tracker alone sends the values.
 */
final class DisplayDataPush {
    private final Method entityData, nonDefault, send;
    private final Constructor<?> setData;
    private final Field connection;

    DisplayDataPush() throws ReflectiveOperationException {
        Class<?> entity = nms("world.entity.Entity");
        entityData = entity.getMethod("getEntityData");
        nonDefault = nms("network.syncher.SynchedEntityData").getMethod("getNonDefaultValues");
        setData = nms("network.protocol.game.ClientboundSetEntityDataPacket").getConstructor(int.class, List.class);
        connection = nms("server.level.ServerPlayer").getField("connection");
        send = nms("server.network.ServerCommonPacketListenerImpl").getMethod("send", nms("network.protocol.Packet"));
    }

    /** Best effort: a display that cannot be written keeps waiting for the tracker. */
    void send(Player viewer, Collection<? extends Entity> drawn) {
        if (!viewer.isOnline()) return;
        Object target;
        try { target = connection.get(RawHandles.of(viewer)); } catch (ReflectiveOperationException | RuntimeException | LinkageError gone) { return; }
        for (Entity e : drawn) {
            if (!(e instanceof Display) || !e.isValid()) continue;
            try {
                Object values = nonDefault.invoke(entityData.invoke(RawHandles.of(e)));
                if (values instanceof List<?> list && !list.isEmpty()) send.invoke(target, setData.newInstance(e.getEntityId(), list));
            } catch (ReflectiveOperationException | RuntimeException | LinkageError skipped) { }
        }
    }

    private static Class<?> nms(String name) throws ClassNotFoundException { return Class.forName("net.minecraft." + name); }
}
