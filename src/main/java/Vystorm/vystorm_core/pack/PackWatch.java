package Vystorm.vystorm_core.pack;

import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import org.bukkit.entity.Player;

/**
 * Notices when Core's resource pack is taken off a player's client by someone else (since 0.73.1): a small Netty
 * handler per player looks at outgoing packets for the "remove resource pack" packet. With no id it removes every
 * server pack (Bukkit {@code setResourcePack}, {@code removeResourcePacks}, adventure requests with {@code replace});
 * with Core's id it removes Core's pack only. The client sends no status for packs the server removed, so this is the
 * only way to see it. Core itself never sends that packet unless {@code exclusive: true}, and then this watch is not
 * attached. Packets pass unchanged; the handler only reads the class name and the id.
 *
 * <p>Attached on Paper 1.20.6+, Paper/Purpur 26.x and Spigot 26.x (Mojang class names at runtime). If the channel
 * cannot be reached, {@link #attach} returns false and Core simply cannot notice a removal there.
 */
final class PackWatch {
    static final String HANDLER = "vystorm_core_pack_watch";

    /** What a packet does to Core's pack. */
    enum Removal { NONE, ALL, OWN }

    private PackWatch() {}

    /**
     * Classifies an outgoing packet: a pop packet without id removes ALL server packs, one with {@code own} removes
     * Core's ({@code OWN}); a bundle counts as its strongest part. Everything else is {@code NONE}. Never throws.
     */
    static Removal classify(Object packet, UUID own) {
        if (packet == null) return Removal.NONE;
        String name = packet.getClass().getSimpleName();
        try {
            if (name.equals("ClientboundResourcePackPopPacket")) {
                Object id = accessor(packet, "id");
                if (!(id instanceof Optional<?> optional) || optional.isEmpty()) return Removal.ALL;
                return own.equals(optional.get()) ? Removal.OWN : Removal.NONE;
            }
            if (name.equals("ClientboundBundlePacket")) {
                Object parts = accessor(packet, "subPackets");
                Removal strongest = Removal.NONE;
                if (parts instanceof Iterable<?> iterable) for (Object part : iterable) {
                    Removal r = classify(part, own);
                    if (r == Removal.ALL) return Removal.ALL;
                    if (r == Removal.OWN) strongest = Removal.OWN;
                }
                return strongest;
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unreadable) {
            return Removal.NONE;
        }
        return Removal.NONE;
    }

    /** A pack push seen on the wire (0.74.0): id, URL, announced SHA-1 (may be blank), required. */
    record Push(UUID id, String url, String hash, boolean required) {}

    /** The pushes in an outgoing packet (a bundle may hold several); empty for anything else. Never throws. */
    static java.util.List<Push> pushes(Object packet) {
        if (packet == null) return java.util.List.of();
        String name = packet.getClass().getSimpleName();
        try {
            if (name.equals("ClientboundResourcePackPushPacket")) {
                Object id = accessor(packet, "id"), url = accessor(packet, "url"), hash = accessor(packet, "hash"), required = accessor(packet, "required");
                if (!(id instanceof UUID uuid) || url == null) return java.util.List.of();
                return java.util.List.of(new Push(uuid, String.valueOf(url), hash == null ? "" : String.valueOf(hash), Boolean.TRUE.equals(required)));
            }
            if (name.equals("ClientboundBundlePacket") && accessor(packet, "subPackets") instanceof Iterable<?> parts) {
                java.util.List<Push> out = new java.util.ArrayList<>();
                for (Object part : parts) out.addAll(pushes(part));
                return out;
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unreadable) {
            return java.util.List.of();
        }
        return java.util.List.of();
    }

    private static Object accessor(Object packet, String name) throws ReflectiveOperationException {
        Method m = packet.getClass().getMethod(name);
        m.setAccessible(true);
        return m.invoke(packet);
    }

    /**
     * Attaches the watch to the player's connection; {@code removed} runs on the Netty thread with the player id and
     * the removal kind. False when the connection could not be reached. Attaching twice is harmless.
     */
    static boolean attach(Player player, UUID own, BiConsumer<UUID, Removal> removed) {
        return attach(player, own, removed, (id, push) -> { });
    }

    /** As {@link #attach(Player, UUID, BiConsumer)}, and {@code pushed} gets every push of ANOTHER pack id (0.74.0). */
    static boolean attach(Player player, UUID own, BiConsumer<UUID, Removal> removed, BiConsumer<UUID, Push> pushed) {
        try {
            Channel channel = channel(player);
            if (channel.pipeline().get(HANDLER) != null) return true;
            UUID id = player.getUniqueId();
            channel.pipeline().addBefore("packet_handler", HANDLER, new ChannelDuplexHandler() {
                @Override public void write(ChannelHandlerContext context, Object packet, ChannelPromise promise) throws Exception {
                    Removal r = classify(packet, own);
                    java.util.List<Push> p = pushes(packet);
                    super.write(context, packet, promise);
                    if (r != Removal.NONE) {
                        try { removed.accept(id, r); } catch (RuntimeException ignored) { }
                    }
                    for (Push push : p) {
                        if (own.equals(push.id())) continue;
                        try { pushed.accept(id, push); } catch (RuntimeException ignored) { }
                    }
                }
            });
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            return false;
        }
    }

    private static Channel channel(Player player) throws ReflectiveOperationException {
        Object handle = Vystorm.vystorm_core.compat.internal.RawHandles.of(player);
        Object listener = field(handle, "connection", "PlayerConnection", "ServerGamePacketListenerImpl");
        Object network = field(listener, "connection", "NetworkManager", "Connection");
        return (Channel) field(network, "channel", "Channel");
    }

    private static Object field(Object object, String name, String... types) throws ReflectiveOperationException {
        for (Class<?> c = object.getClass(); c != null; c = c.getSuperclass()) {
            try { Field f = c.getDeclaredField(name); f.setAccessible(true); return f.get(object); } catch (NoSuchFieldException absent) { }
        }
        for (Class<?> c = object.getClass(); c != null; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                for (String type : types) if (f.getType().getSimpleName().equals(type)) { f.setAccessible(true); return f.get(object); }
            }
        }
        throw new NoSuchFieldException(object.getClass().getName() + "." + name);
    }
}
