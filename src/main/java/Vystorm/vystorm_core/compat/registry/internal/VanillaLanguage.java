package Vystorm.vystorm_core.compat.registry.internal;

import java.lang.reflect.Method;

/**
 * The server's own English names (0.74.0): {@code net.minecraft.locale.Language}, which the dedicated server loads from
 * the {@code en_us.json} inside its own jar. Read by reflection only (Mojang names on Paper 1.20.6, Paper/Purpur and
 * Spigot 26.x); Core ships and copies none of these texts. When the class cannot be reached every answer is "unknown"
 * and names are made from the ids. Core-internal.
 */
public interface VanillaLanguage {
    /** Whether the server has a text for this key. */
    boolean has(String key);

    /** The English text, or null. */
    String get(String key);

    VanillaLanguage NONE = new VanillaLanguage() {
        @Override public boolean has(String key) { return false; }
        @Override public String get(String key) { return null; }
    };

    /** The server's language table, or {@link #NONE}. */
    static VanillaLanguage server() {
        try {
            Class<?> type = Class.forName("net.minecraft.locale.Language");
            Object instance = type.getMethod("getInstance").invoke(null);
            Method has = type.getMethod("has", String.class);
            Method get = type.getMethod("getOrDefault", String.class);
            return new VanillaLanguage() {
                @Override public boolean has(String key) {
                    try { return key != null && (Boolean) has.invoke(instance, key); } catch (ReflectiveOperationException | RuntimeException e) { return false; }
                }
                @Override public String get(String key) {
                    if (!has(key)) return null;
                    try { return (String) get.invoke(instance, key); } catch (ReflectiveOperationException | RuntimeException e) { return null; }
                }
            };
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return NONE;
        }
    }
}
