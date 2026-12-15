package Vystorm.vystorm_core.compat.internal;

import java.lang.reflect.Method;

/**
 * The server's own object behind a Bukkit player, for reaching his network connection only (0.88.0). Folia checks the
 * owning region in {@code getHandle()}, so a packet sent from another thread (the global region thread, a Netty
 * thread) failed there although sending is thread-safe; Folia's {@code getHandleRaw()} skips that check. Elsewhere it
 * is {@code getHandle()} as before. Never read or change game state through what this returns.
 *
 * <p>Internal: not part of the public API; may change or disappear in any version.
 */
@org.jetbrains.annotations.ApiStatus.Internal
public final class RawHandles {
    private RawHandles() {}

    /** {@code getHandleRaw()} of the class when it has one (Folia), else {@code getHandle()}. */
    public static Method method(Class<?> craft) throws NoSuchMethodException {
        try { return craft.getMethod("getHandleRaw"); }
        catch (NoSuchMethodException notFolia) { return craft.getMethod("getHandle"); }
    }

    /** The handle of {@code craft} through {@link #method}. */
    public static Object of(Object craft) throws ReflectiveOperationException { return method(craft.getClass()).invoke(craft); }
}
