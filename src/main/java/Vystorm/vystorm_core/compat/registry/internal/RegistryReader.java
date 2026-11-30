package Vystorm.vystorm_core.compat.registry.internal;

import Vystorm.vystorm_core.compat.registry.RegistryKind;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Reads the vanilla registries through {@code org.bukkit.Registry} by reflection only (0.74.0). The field names and the
 * element types differ between versions (Paper 1.20.6: {@code Attribute} and {@code Biome} are enums; 26.x: interfaces;
 * Paper 26.x adds {@code MOB_EFFECT} next to {@code EFFECT}); every call goes through {@link Method#invoke}, so no
 * compiled call site can break on another shape. Core-internal.
 */
public final class RegistryReader {
    /** Gives the value of a static field of {@code org.bukkit.Registry} by name, or null. */
    private final Function<String, Object> fields;

    public RegistryReader(Function<String, Object> fields) { this.fields = fields; }

    /** The server's {@code org.bukkit.Registry}. */
    public static RegistryReader server() {
        return new RegistryReader(name -> {
            try {
                Field f = Class.forName("org.bukkit.Registry").getField(name);
                return f.get(null);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError missing) {
                return null;
            }
        });
    }

    /** The entries of one registry: id, the server API's translation key, max level; filtered per kind. */
    public List<RegistryCatalog.Raw> read(RegistryKind kind) {
        Iterable<?> registry = null;
        for (String name : kind.registryFields()) {
            if (fields.apply(name) instanceof Iterable<?> it) { registry = it; break; }
        }
        if (registry == null) return List.of();
        Map<String, RegistryCatalog.Raw> out = new LinkedHashMap<>();
        for (Object value : registry) {
            try {
                String id = id(value);
                if (id == null || out.containsKey(id) || !keep(kind, value, id)) continue;
                out.put(id, new RegistryCatalog.Raw(id, translationKey(value), kind == RegistryKind.ENCHANTMENT ? intCall(value, "getMaxLevel") : 0));
            } catch (RuntimeException | LinkageError odd) {
                // one strange entry (a removed enum constant, a broken datapack entry) must not hide the rest
            }
        }
        return new ArrayList<>(out.values());
    }

    static boolean keep(RegistryKind kind, Object value, String id) {
        return switch (kind) {
            case ITEM -> !id.endsWith(":air") && !id.endsWith("_air") && !boolCall(value, "isLegacy", false) && boolCall(value, "isItem", true);
            case ENTITY_TYPE -> boolCall(value, "isSpawnable", false) && !id.endsWith(":player");
            case BIOME -> !id.equals("minecraft:custom");
            default -> true;
        };
    }

    static String id(Object value) {
        Object key = call(value, "getKey");
        if (key == null) key = call(value, "key");
        return key == null ? null : key.toString();
    }

    /** {@code translationKey()} (Paper, Adventure) or {@code getTranslationKey()} (Bukkit), when the server has one. */
    static String translationKey(Object value) {
        for (String name : List.of("translationKey", "getTranslationKey")) {
            if (call(value, name) instanceof String key && !key.isBlank()) return key;
        }
        return null;
    }

    static Object call(Object target, String method) {
        try {
            Method m = target.getClass().getMethod(method);
            m.setAccessible(true);
            return m.invoke(target);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError none) {
            return null;
        }
    }

    static boolean boolCall(Object target, String method, boolean fallback) {
        return call(target, method) instanceof Boolean b ? b : fallback;
    }

    static int intCall(Object target, String method) {
        return call(target, method) instanceof Integer i ? i : 0;
    }
}
