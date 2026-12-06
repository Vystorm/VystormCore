package Vystorm.vystorm_core.packet.internal.view;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.List;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;

/** 26.2/26.3 attribute packet adapter. Only real() reads the live attribute, on the server thread. */
final class AttributePackets {
    final Class<?> type;
    private final Constructor<?> fromInstances, fromSnapshots, snapshot;
    private final Field instanceHandle;
    private final Method entityId, values, attribute;

    static AttributePackets load() throws ReflectiveOperationException {
        String packet = ViewNms.P + "ClientboundUpdateAttributesPacket";
        return new AttributePackets(ViewNms.cls(packet), ViewNms.cls(packet + "$AttributeSnapshot"),
                ViewNms.cls("net.minecraft.core.Holder"), ViewNms.cls("org.bukkit.craftbukkit.attribute.CraftAttributeInstance"));
    }

    AttributePackets(Class<?> type, Class<?> entry, Class<?> holder, Class<?> craftInstance) throws ReflectiveOperationException {
        this.type = type;
        entityId = type.getMethod("getEntityId");
        values = type.getMethod("getValues");
        attribute = entry.getMethod("attribute");
        fromInstances = type.getConstructor(int.class, Collection.class);
        fromSnapshots = type.getDeclaredConstructor(int.class, List.class);
        fromSnapshots.setAccessible(true);
        snapshot = entry.getDeclaredConstructor(holder, double.class, Collection.class);
        instanceHandle = craftInstance.getDeclaredField("handle");
        instanceHandle.setAccessible(true);
    }

    Object real(Player p, Attribute key) throws ReflectiveOperationException {
        var instance = p.getAttribute(key);
        return instance == null ? null : fromInstances.newInstance(p.getEntityId(), List.of(instanceHandle.get(instance)));
    }

    int entity(Object packet) { return (int) ViewNms.call(entityId, packet); }
    List<?> entries(Object packet) { return (List<?>) ViewNms.call(values, packet); }
    Object key(Object entry) { return ViewNms.call(attribute, entry); }

    Object snapshot(Object key, double base) throws ReflectiveOperationException {
        return snapshot.newInstance(key, base, List.of());
    }

    Object packet(int entity, List<?> entries) throws ReflectiveOperationException {
        return fromSnapshots.newInstance(entity, entries);
    }
}
