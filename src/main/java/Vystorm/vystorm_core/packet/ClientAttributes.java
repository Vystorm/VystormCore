package Vystorm.vystorm_core.packet;

import Vystorm.vystorm_core.packet.internal.view.PacketViewRuntime;
import org.bukkit.Bukkit;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/** Per-player client attribute bases. Server thread only. @since 0.79.0 */
public final class ClientAttributes {
    private static final StackWalker CALLERS = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);

    private ClientAttributes() {}

    private static PacketViewRuntime runtime() {
        if (!Bukkit.isPrimaryThread()) throw new IllegalStateException("ClientAttributes requires the server thread");
        return PacketViewRuntime.get();
    }

    public static boolean supported() { return runtime().attributesSupported(); }

    /** The calling plugin owns the override. A subsequent set takes ownership. */
    public static void set(Player player, Attribute attribute, double value) {
        if (!supported()) return;
        Plugin owner = CALLERS.walk(frames -> frames.map(StackWalker.StackFrame::getDeclaringClass)
                .filter(type -> type.getClassLoader() != ClientAttributes.class.getClassLoader())
                .map(type -> {
                    try { return JavaPlugin.getProvidingPlugin(type); }
                    catch (IllegalArgumentException ignored) { return null; }
                }).filter(java.util.Objects::nonNull).findFirst().orElse(null));
        if (owner == null) throw new IllegalStateException("Use set(owner, player, attribute, value) outside a plugin call");
        set(owner, player, attribute, value);
    }

    /** Explicit owner for shared libraries. Sends the base with an empty modifier list. */
    public static void set(Plugin owner, Player player, Attribute attribute, double value) {
        runtime().setAttribute(owner, player, attribute, value);
    }

    /** Sends the current server base and modifiers for an overridden attribute. */
    public static void clear(Player player, Attribute attribute) { runtime().clearAttribute(player, attribute); }

    /** Restores every active override owned by the plugin. */
    public static void clearAll(Plugin owner) { runtime().clearAttributes(owner); }
}
