package Vystorm.vystorm_core.pack.internal;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import org.bukkit.plugin.Plugin;

/**
 * Pack files that Core writes for plugins (item looks, mob models): one pack module per plugin namespace
 * ({@code content-<namespace>}, owned by the plugin). Both looks and models of one plugin end up in the same module,
 * because the asset registry gives a namespace to exactly one module. There are no vanilla overrides
 * ({@code assets/minecraft/}): Core's pack targets 1.21.4+ clients, which use {@code item_model} instead.
 *
 * <p>A plugin may only write into its own namespace: its name in lower case ({@link #namespaceOf}); every file must
 * lie under {@code assets/<namespace>/}. Thread-safe. Internal: not part of the public API.
 */
public final class ContentAssets {
    /** Registers or replaces a pack module (production: {@code ResourcePacks.register}, which schedules a rebuild). */
    @FunctionalInterface
    public interface Registrar {
        void register(Plugin owner, String module, List<String> namespaces, Map<String, byte[]> files, int priority);
    }

    static final int PRIORITY = 10;

    private static volatile ContentAssets shared;

    private final Registrar registrar;
    private final Map<String, Plugin> owners = new HashMap<>();
    private final Map<String, Map<String, Map<String, byte[]>>> parts = new HashMap<>();

    public ContentAssets(Registrar registrar) {
        this.registrar = Objects.requireNonNull(registrar, "registrar");
    }

    /** Core's instance, writing into Core's resource pack. */
    public static ContentAssets shared() {
        ContentAssets current = shared;
        if (current != null) return current;
        synchronized (ContentAssets.class) {
            if (shared == null) shared = new ContentAssets(Vystorm.vystorm_core.pack.ResourcePacks::register);
            return shared;
        }
    }

    /** The namespace a plugin may write: its name in lower case, other characters as {@code _}. */
    public static String namespaceOf(Plugin owner) {
        return owner.getName().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_.-]", "_");
    }

    /** Throws when {@code namespace} is not the owner's own namespace. */
    public static void checkNamespace(Plugin owner, String namespace) {
        Objects.requireNonNull(owner, "owner");
        String own = namespaceOf(owner);
        if (!own.equals(namespace))
            throw new IllegalArgumentException("Plugin " + owner.getName() + " may only use its own namespace '" + own + "', not '" + namespace + "'");
    }

    /** Adds or replaces one contribution ({@code part}, e.g. {@code look/blood_helmet}) to the owner's namespace module. */
    public synchronized void put(Plugin owner, String namespace, String part, Map<String, byte[]> files) {
        checkNamespace(owner, namespace);
        String own = "assets/" + namespace + "/";
        for (String path : files.keySet())
            if (!path.startsWith(own)) throw new IllegalArgumentException("Pack file " + path + " of " + owner.getName() + " is outside " + own);
        owners.put(namespace, owner);
        parts.computeIfAbsent(namespace, n -> new LinkedHashMap<>()).put(part, Map.copyOf(files));
        publish(namespace);
    }

    /** Removes one contribution. */
    public synchronized void remove(Plugin owner, String namespace, String part) {
        Map<String, Map<String, byte[]>> of = parts.get(namespace);
        if (of == null || owners.get(namespace) != owner || of.remove(part) == null) return;
        publish(namespace);
    }

    private void publish(String namespace) {
        Map<String, byte[]> files = new TreeMap<>();
        parts.getOrDefault(namespace, Map.of()).values().forEach(files::putAll);
        registrar.register(owners.get(namespace), "content-" + namespace, List.of(namespace), files, PRIORITY);
    }

    /** Forgets everything of a disabled plugin. Its namespace module is dropped by the resource pack itself. */
    public synchronized void release(Plugin owner) {
        owners.entrySet().removeIf(e -> {
            if (e.getValue() != owner) return false;
            parts.remove(e.getKey());
            return true;
        });
    }
}
