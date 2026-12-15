package Vystorm.vystorm_core.screen.internal;

import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;

/**
 * 0.74.0: keeps the vanilla HUD (hotbar, hearts, food, armour, air, XP bar and level, the held item and the hand) off
 * a PINNED screen. Server thread only, except {@link Client} callbacks.
 * <p>
 * The client draws the HUD after the world, so no text display can lie on top of it, and no shader the server controls
 * knows whether a screen is open. What the client does check is its own game mode: {@code Hud.extractHotbarAndDecorations}
 * draws the item hotbar only outside spectator mode, hearts and food only when {@code canHurtPlayer()}, the XP bar and
 * level only when {@code hasExperience()}, and {@code GameRenderer} draws hand and held item only outside spectator mode
 * (26.2 and 26.3 client alike). Those all read the LOCAL game mode, which the game event "game mode changed" sets on its
 * own. Whether the player IS a spectator (no collision, scroll wheel = flight speed, hotbar keys = spectator menu,
 * player list) is read from the player list entry, which this does not touch. So only this player's client is told
 * "spectator" while the screen is open and the real mode again when it closes; the server keeps the real game mode.
 * <p>
 * The one input that changes: the attack key. A local spectator sends no arm swing and no attack; it sends
 * {@code ServerboundSpectatorActionPacket} instead (the server ignores it for non-spectators). A small read-only
 * handler in the player's connection turns that packet into a left click on the screen. If that handler cannot be
 * attached, the HUD is left as it is (left clicks would be lost otherwise).
 * <p>
 * Nothing is saved: a disconnect, a respawn and a world change send the real game mode anyway.
 */
final class ScreenHud {
    /** Game type ids of the game event and the login/respawn packets. */
    static int gameTypeId(GameMode mode) {
        if (mode == null) return 0;
        return switch (mode) {
            case CREATIVE -> 1;
            case ADVENTURE -> 2;
            case SPECTATOR -> 3;
            default -> 0;
        };
    }

    static final int SPECTATOR = 3;

    /** The connection side; {@link Live} on a server, a recording stand-in in tests. */
    interface Client {
        /** Tells only this player's client that its game mode is {@code gameTypeId}. False when it could not be sent. */
        boolean gameMode(Player player, int gameTypeId);

        /**
         * Makes sure {@code attackKey} runs (on any thread) whenever this player's client reports the attack key as a
         * spectator. False when the connection cannot be hooked.
         */
        boolean listen(Player player, Runnable attackKey);

        /**
         * 0.83.1: from now on chat lines are queued and action bar text is not shown for this player (see
         * {@link ChatHold}); only after {@link #listen} succeeded.
         */
        default void holdChat(Player player) { }

        /** 0.83.1: the queued chat goes out in order (and a recent action bar text), then everything passes again. */
        default void releaseChat(Player player) { }

        /** 0.83.1: Core stops: every held chat goes out. */
        default void releaseAllChat() { }

        Client NONE = new Client() {
            @Override public boolean gameMode(Player player, int gameTypeId) { return false; }
            @Override public boolean listen(Player player, Runnable attackKey) { return false; }
        };
    }

    private static final class Held {
        Object holder;
        final boolean flyingBefore;
        Held(Object holder, boolean flyingBefore) { this.holder = holder; this.flyingBefore = flyingBefore; }
    }

    private final Map<UUID, Held> held = new java.util.concurrent.ConcurrentHashMap<>();   // Folia: players on many region threads
    /** Players whose client is in the presented spectator mode now; read by the connection handler. */
    private final Set<UUID> presented = ConcurrentHashMap.newKeySet();
    private volatile Client client = Client.NONE;
    private volatile BooleanSupplier enabled = () -> false;
    /** Runs a left click of the screen for a player; set by the runtime, called on the server thread. */
    private volatile Consumer<Player> click = p -> { };
    /** Hands a task from a Netty thread to the server thread. */
    private volatile Consumer<Runnable> serverThread = Runnable::run;
    /** Folia (0.88.0): hands a task about a player to his own thread; null elsewhere (then {@link #serverThread}). */
    private volatile java.util.function.BiConsumer<Player, Runnable> playerThread;

    void playerThread(java.util.function.BiConsumer<Player, Runnable> handOver) { this.playerThread = handOver; }

    void use(Client client, BooleanSupplier enabled, Consumer<Runnable> serverThread) {
        this.client = client == null ? Client.NONE : client;
        this.enabled = enabled == null ? () -> false : enabled;
        if (serverThread != null) this.serverThread = serverThread;
    }

    void onClick(Consumer<Player> click) { if (click != null) this.click = click; }

    boolean enabled() {
        try { return enabled.getAsBoolean(); } catch (RuntimeException broken) { return false; }
    }

    boolean holds(Player player) { return held.containsKey(player.getUniqueId()); }

    /**
     * {@code holder} (a PINNED screen) wants the HUD hidden. A later holder takes over (a screen that replaces another).
     * True when the HUD is hidden now.
     */
    boolean hide(Player player, Object holder) {
        UUID id = player.getUniqueId();
        Held state = held.get(id);
        if (state != null) { state.holder = holder; return true; }
        if (!enabled()) return false;
        try { if (player.getGameMode() == GameMode.SPECTATOR) return false; } catch (RuntimeException | LinkageError unknown) { return false; }
        Client c = client;
        try { if (!c.listen(player, () -> attackKey(player, id))) return false; } catch (RuntimeException | LinkageError noHook) { return false; }
        boolean flying;
        try { flying = player.isFlying(); } catch (RuntimeException | LinkageError unknown) { flying = false; }
        presented.add(id);
        boolean sent;
        try { sent = c.gameMode(player, SPECTATOR); } catch (RuntimeException | LinkageError failed) { sent = false; }
        if (!sent) { presented.remove(id); return false; }
        held.put(id, new Held(holder, flying));
        try { c.holdChat(player); } catch (RuntimeException | LinkageError noHold) { }
        return true;
    }

    /** Gives a hidden HUD to {@code holder} without showing it in between; nothing when the HUD is not hidden. */
    void handOver(Player player, Object holder) {
        Held state = held.get(player.getUniqueId());
        if (state != null) state.holder = holder;
    }

    /** {@code holder} no longer needs it; when it is the current holder, the client gets its real game mode back. */
    void show(Player player, Object holder) {
        Held state = held.get(player.getUniqueId());
        if (state == null || state.holder != holder) return;
        restore(player, state);
    }

    /** Gives the HUD back whoever holds it (quit, plugin disable). */
    void release(Player player) {
        Held state = held.get(player.getUniqueId());
        if (state != null) restore(player, state);
    }

    void releaseAll(Iterable<? extends Player> online) {
        for (Player player : online) release(player);
        held.clear();
        presented.clear();
        try { client.releaseAllChat(); } catch (RuntimeException | LinkageError noHold) { }
    }

    /**
     * The server changed the player's real game mode while the HUD is hidden: its own packet put the client back into
     * that mode, so the client is told "spectator" again (call this after the server's packet went out).
     */
    void again(Player player) {
        if (!holds(player)) return;
        try {
            if (player.getGameMode() == GameMode.SPECTATOR) { release(player); return; }
            client.gameMode(player, SPECTATOR);
        } catch (RuntimeException | LinkageError ignored) { }
    }

    private void restore(Player player, Held state) {
        UUID id = player.getUniqueId();
        held.remove(id);
        presented.remove(id);
        try { client.releaseChat(player); } catch (RuntimeException | LinkageError noHold) { }
        boolean online;
        try { online = player.isOnline(); } catch (RuntimeException | LinkageError unknown) { online = true; }
        if (!online) return;   // a rejoin sends the real game mode in the login packet
        try { client.gameMode(player, gameTypeId(player.getGameMode())); } catch (RuntimeException | LinkageError ignored) { }
        // the local spectator mode set the client's abilities (flying, may fly): the server's own abilities again
        try {
            boolean allow = player.getAllowFlight();
            player.setAllowFlight(allow);   // sends the abilities packet
            if (allow && player.isFlying() != state.flyingBefore) player.setFlying(state.flyingBefore);
        } catch (RuntimeException | LinkageError ignored) { }
    }

    /** Netty thread: the client pressed the attack key while it thinks it is a spectator. */
    private void attackKey(Player player, UUID id) {
        if (!presented.contains(id)) return;
        java.util.function.BiConsumer<Player, Runnable> own = playerThread;
        Runnable press = () -> {
            if (presented.contains(id)) click.accept(player);
        };
        if (own != null) own.accept(player, press);
        else serverThread.accept(press);
    }

    // ---- live connection ----------------------------------------------------------------------------------------

    /** Reflection on the server's own classes (Mojang names: Paper 1.20.6+, Purpur, Spigot 26.x). */
    static final class Live implements Client {
        static final String HANDLER = "vystorm_core_screen_hud";
        /** Simple names of the packet a local spectator sends for the attack key (26.x). */
        static final List<String> ATTACK_KEY = List.of("ServerboundSpectatorActionPacket");

        private final Map<UUID, Runnable> listeners = new ConcurrentHashMap<>();
        /** 0.83.1: the tap of every hooked player, for holding chat. */
        private final Map<UUID, Tap> taps = new ConcurrentHashMap<>();
        private volatile Object changeGameMode;
        private volatile Constructor<?> eventPacket;
        private volatile boolean broken;

        @Override public boolean gameMode(Player player, int gameTypeId) {
            if (broken) return false;
            try {
                Object packet = packet(gameTypeId);
                Object handle = Vystorm.vystorm_core.compat.internal.RawHandles.of(player);
                Object connection = handle.getClass().getField("connection").get(handle);
                connection.getClass().getMethod("send", Class.forName("net.minecraft.network.protocol.Packet")).invoke(connection, packet);
                return true;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                broken = true;
                return false;
            }
        }

        private Object packet(int gameTypeId) throws ReflectiveOperationException {
            if (eventPacket == null) {
                Class<?> type = Class.forName("net.minecraft.network.protocol.game.ClientboundGameEventPacket");
                Object change = type.getField("CHANGE_GAME_MODE").get(null);
                Constructor<?> found = null;
                for (Constructor<?> c : type.getConstructors()) {
                    Class<?>[] p = c.getParameterTypes();
                    if (p.length == 2 && p[0].isInstance(change) && p[1] == float.class) { found = c; break; }
                }
                if (found == null) throw new NoSuchMethodException("ClientboundGameEventPacket(Type, float)");
                changeGameMode = change;
                eventPacket = found;
            }
            return eventPacket.newInstance(changeGameMode, (float) gameTypeId);
        }

        @Override public boolean listen(Player player, Runnable attackKey) {
            UUID id = player.getUniqueId();
            try {
                Channel channel = channel(player);
                listeners.put(id, attackKey);
                if (channel.pipeline().get(HANDLER) instanceof Tap tap && taps.get(id) == tap) return true;
                if (channel.pipeline().get(HANDLER) != null) channel.pipeline().remove(HANDLER);   // left by an earlier Core
                Tap tap = new Tap(channel.eventLoop(), () -> listeners.get(id), () -> { listeners.remove(id); taps.remove(id); });
                channel.pipeline().addBefore("packet_handler", HANDLER, tap);
                taps.put(id, tap);
                return true;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                listeners.remove(id);
                return false;
            }
        }

        @Override public void holdChat(Player player) {
            Tap tap = taps.get(player.getUniqueId());
            if (tap != null) tap.hold();
        }

        @Override public void releaseChat(Player player) {
            Tap tap = taps.get(player.getUniqueId());
            if (tap != null) tap.release();
        }

        @Override public void releaseAllChat() {
            for (Tap tap : taps.values()) tap.release();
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

    /**
     * The handler in one player's connection: turns the spectator attack key into a left click and, while a screen
     * holds it (0.83.1), keeps chat and action bar text back ({@link ChatHold}). Everything that touches the hold runs
     * on the channel's event loop, so queued chat leaves in exactly the order it came.
     */
    static final class Tap extends ChannelDuplexHandler {
        private final java.util.function.Supplier<Runnable> attackKey;
        private final Runnable gone;
        private final java.util.function.LongSupplier clock;
        private final io.netty.util.concurrent.EventExecutor loop;
        private volatile ChannelHandlerContext context;
        /** Read and written on the event loop only. */
        private ChatHold hold;

        Tap(io.netty.util.concurrent.EventExecutor loop, java.util.function.Supplier<Runnable> attackKey, Runnable gone) {
            this(loop, attackKey, gone, System::currentTimeMillis);
        }

        /** {@code loop}: the channel's event loop (the handler's context arrives on it later than this handler). */
        Tap(io.netty.util.concurrent.EventExecutor loop, java.util.function.Supplier<Runnable> attackKey, Runnable gone, java.util.function.LongSupplier clock) {
            this.loop = loop;
            this.attackKey = attackKey;
            this.gone = gone;
            this.clock = clock;
        }

        @Override public void handlerAdded(ChannelHandlerContext context) { this.context = context; }

        /** Starts holding (any thread); packets already on their way before this pass. */
        void hold() { onLoop(() -> { if (hold == null) hold = new ChatHold(); }); }

        /** Stops holding (any thread): the queue goes out in order, after every packet written before this call. */
        void release() {
            onLoop(() -> {
                ChatHold h = hold;
                hold = null;
                if (h != null) send(h.release(clock.getAsLong()));
            });
        }

        boolean holding() { return hold != null; }

        private void onLoop(Runnable task) {
            if (loop.inEventLoop()) task.run();
            else { try { loop.execute(task); } catch (RuntimeException rejected) { } }
        }

        /** Writes held packets towards the client (past this handler), with their own promise where they kept one. */
        private void send(List<ChatHold.Held> packets) {
            ChannelHandlerContext c = context;
            if (c == null || packets.isEmpty()) return;
            for (ChatHold.Held held : packets) {
                if (held.promise() instanceof io.netty.channel.ChannelPromise promise) c.write(held.packet(), promise);
                else c.write(held.packet(), c.voidPromise());
            }
            c.flush();
        }

        @Override public void write(ChannelHandlerContext context, Object packet, io.netty.channel.ChannelPromise promise) throws Exception {
            ChatHold h = hold;
            if (h != null) {
                java.util.List<List<ChatHold.Held>> early = new java.util.ArrayList<>(1);
                boolean held;
                try { held = h.offer(packet, promise, clock.getAsLong(), early::add); }
                catch (RuntimeException failed) { held = false; }
                for (List<ChatHold.Held> batch : early) send(batch);
                if (held) {
                    if (ChatHold.kind(packet) != ChatHold.Kind.CHAT) promise.trySuccess();   // a hidden bar is done
                    return;
                }
            }
            super.write(context, packet, promise);
        }

        @Override public void channelRead(ChannelHandlerContext context, Object packet) throws Exception {
            if (ATTACK_KEY_PACKETS.contains(packet.getClass().getSimpleName())) {
                Runnable r = attackKey.get();
                if (r != null) { try { r.run(); } catch (RuntimeException ignored) { } }
            }
            ChatHold h = hold;
            if (h != null && ChatHold.chatInput(packet)) send(h.chatUsed());
            super.channelRead(context, packet);
        }

        @Override public void channelInactive(ChannelHandlerContext context) throws Exception {
            hold = null;   // the client is gone: nothing left to show
            gone.run();
            super.channelInactive(context);
        }
    }

    /** Simple names of the packet a local spectator sends for the attack key (26.x). */
    static final List<String> ATTACK_KEY_PACKETS = Live.ATTACK_KEY;
}
