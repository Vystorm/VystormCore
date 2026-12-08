package Vystorm.vystorm_core.screen.internal;

import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 0.83.1: chat lines and action bar text kept off a PINNED screen. The client draws both after the world, so they lay
 * over every screen (seen with the Estates set-up bar and its chat line over the Estates hub), and no shader knows that
 * a screen is open. So the server holds them back while the screen is open:
 * <ul>
 *   <li>Chat (system lines, player chat, disguised chat, deleted-message notices) is queued in arrival order and sent
 *       when the screen closes. Nothing is dropped and the order stays (signed player chat carries a running index the
 *       client checks). When the player sends chat or a command himself (his chat box is open, so he sees the chat
 *       anyway), or {@link #LIMIT} lines are waiting, the queue goes out at once and chat passes from then on.</li>
 *   <li>Action bar text is not shown while the screen is open; empty action bar text passes (it clears the bar). The
 *       last held text is sent again at the close when it is younger than {@link #BAR_KEEP_MILLIS} (the client shows a
 *       bar for 3 s), so a status line that a plugin repeats shows again at once.</li>
 * </ul>
 * One instance per player and screen; all methods run on that player's Netty event loop (not thread-safe).
 * Packets are recognised by their simple class name (Mojang names on Paper 1.20.6+, Purpur and Spigot 26.x).
 */
final class ChatHold {
    static final int LIMIT = 200;
    static final long BAR_KEEP_MILLIS = 3000L;

    enum Kind { CHAT, BAR, BAR_CLEAR, OTHER }

    static final String ACTION_BAR = "ClientboundSetActionBarTextPacket";
    static final String SYSTEM_CHAT = "ClientboundSystemChatPacket";
    static final Set<String> CHAT = Set.of("ClientboundPlayerChatPacket", "ClientboundDisguisedChatPacket", "ClientboundDeleteChatPacket");
    /** What the client sends when its player types in the chat box: chat line, command, signed command. */
    static final Set<String> CHAT_INPUT = Set.of("ServerboundChatPacket", "ServerboundChatCommandPacket", "ServerboundChatCommandSignedPacket");

    /** A packet and its write promise (or null), as handed to the connection. */
    record Held(Object packet, Object promise) { }

    private final ArrayDeque<Held> queue = new ArrayDeque<>();
    private Object bar;
    private long barAt;
    private boolean chatPasses;

    /**
     * An outgoing packet. True when it is held (queued or not shown): the caller must not write it. A not shown action
     * bar is the caller's to complete ({@code promise} success), queued chat keeps its promise until {@link #release}.
     * {@code flushNow} receives the queue when the limit is reached; write it before {@code packet} goes on.
     */
    boolean offer(Object packet, Object promise, long now, java.util.function.Consumer<List<Held>> flushNow) {
        switch (kind(packet)) {
            case BAR -> { bar = packet; barAt = now; return true; }
            case BAR_CLEAR -> { bar = null; return false; }
            case CHAT -> {
                if (chatPasses) return false;
                queue.add(new Held(packet, promise));
                if (queue.size() >= LIMIT) { chatPasses = true; flushNow.accept(drain()); }
                return true;
            }
            default -> { return false; }
        }
    }

    /** An incoming packet; true when it shows the player uses the chat box (then the queue must go out at once). */
    static boolean chatInput(Object packet) { return packet != null && CHAT_INPUT.contains(packet.getClass().getSimpleName()); }

    /** The player typed in the chat box: from now on chat passes; returns what was waiting. */
    List<Held> chatUsed() {
        chatPasses = true;
        return drain();
    }

    /** The screen closed: the queued chat in order, then the last action bar text when it is recent (promise null). */
    List<Held> release(long now) {
        List<Held> out = drain();
        if (bar != null && now - barAt < BAR_KEEP_MILLIS) out.add(new Held(bar, null));
        bar = null;
        return out;
    }

    int waiting() { return queue.size(); }

    private List<Held> drain() {
        List<Held> out = new ArrayList<>(queue);
        queue.clear();
        return out;
    }

    // ---- classifying ----------------------------------------------------------------------------------------------

    static Kind kind(Object packet) {
        if (packet == null) return Kind.OTHER;
        String name = packet.getClass().getSimpleName();
        if (CHAT.contains(name)) return Kind.CHAT;
        if (ACTION_BAR.equals(name)) return empty(call(packet, "text")) ? Kind.BAR_CLEAR : Kind.BAR;
        if (SYSTEM_CHAT.equals(name)) {
            Object overlay = call(packet, "overlay");
            if (!(overlay instanceof Boolean b) || !b) return Kind.CHAT;   // unknown form: a chat line is the safe guess
            return empty(call(packet, "content")) ? Kind.BAR_CLEAR : Kind.BAR;
        }
        return Kind.OTHER;
    }

    /** Text of a Minecraft (or Adventure) component is empty; false when it cannot be read. */
    static boolean empty(Object component) {
        if (component == null) return false;
        if (component instanceof net.kyori.adventure.text.Component adventure) {
            try {
                return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(adventure).isEmpty();
            } catch (RuntimeException | LinkageError unreadable) {
                return false;
            }
        }
        Object text = call(component, "getString");
        return text instanceof String s && s.isEmpty();
    }

    private static final Map<String, Method> METHODS = new ConcurrentHashMap<>();
    private static final Method NONE;
    static {
        try { NONE = Object.class.getMethod("hashCode"); } catch (NoSuchMethodException impossible) { throw new IllegalStateException(impossible); }
    }

    /** Calls a public no-argument method; null when there is none or it fails. */
    private static Object call(Object target, String name) {
        Method method = METHODS.computeIfAbsent(target.getClass().getName() + "#" + name, key -> {
            for (Class<?> c = target.getClass(); c != null; c = c.getSuperclass()) {
                try {
                    Method m = c.getDeclaredMethod(name);
                    m.setAccessible(true);
                    return m;
                } catch (NoSuchMethodException | RuntimeException absent) { }
            }
            try { Method m = target.getClass().getMethod(name); m.setAccessible(true); return m; } catch (NoSuchMethodException | RuntimeException absent) { return NONE; }
        });
        if (method == NONE) return null;
        try { return method.invoke(target); } catch (ReflectiveOperationException | RuntimeException | LinkageError failed) { return null; }
    }
}
