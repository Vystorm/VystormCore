package Vystorm.vystorm_core.singeltons.internal;

import Vystorm.vystorm_core._parsersDebuggerEtc.debugger.DebugMessages;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Manager overrides with an owner (0.91.0): when the plugin that replaced a manager is disabled, the manager goes back
 * to the implementation that was active before the first owned override (normally Core's default). An override that
 * was replaced again by someone else in the meantime is left alone. Thread-safe. Internal.
 */
public final class OwnedOverrides {
    private record Slot(Plugin owner, Object impl, Object fallback, Consumer<Object> set, Supplier<Object> current) { }

    private final Map<String, Slot> slots = new HashMap<>();
    private final Map<String, Object> defaults = new HashMap<>();

    /** Replaces the manager {@code name} for {@code owner}; {@code set} is the plain override (rejects null itself). */
    @SuppressWarnings("unchecked")
    public <T> void apply(Plugin owner, String name, Supplier<T> current, Consumer<T> set, T replacement) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(replacement, "replacement");
        synchronized (this) {
            defaults.computeIfAbsent(name, k -> current.get());
            set.accept(replacement);
            slots.put(name, new Slot(owner, replacement, defaults.get(name), (Consumer<Object>) set, (Supplier<Object>) current));
        }
        DebugMessages.mid("[API] " + name + " replaced by " + owner.getName() + " (goes back when it is disabled)");
    }

    /** Puts back the default of every manager this plugin still replaces (Core calls it when a plugin is disabled). */
    public int release(Plugin owner) {
        if (owner == null) return 0;
        List<String> reverted = new ArrayList<>();
        synchronized (this) {
            for (var it = slots.entrySet().iterator(); it.hasNext(); ) {
                var entry = it.next();
                Slot slot = entry.getValue();
                if (slot.owner() != owner) continue;
                it.remove();
                if (slot.current().get() != slot.impl()) continue;
                try {
                    slot.set().accept(slot.fallback());
                    reverted.add(entry.getKey());
                } catch (RuntimeException | LinkageError failure) {
                    DebugMessages.high("[API] Could not put back " + entry.getKey() + " after " + owner.getName() + " was disabled", failure);
                }
            }
        }
        if (!reverted.isEmpty()) DebugMessages.mid("[API] " + owner.getName() + " disabled; default back for " + String.join(", ", reverted));
        return reverted.size();
    }

    /** The plugin that replaced the manager {@code name}, if it was replaced with an owner and is still in place. */
    public synchronized Optional<Plugin> owner(String name) {
        Slot slot = slots.get(name);
        return slot == null || slot.current().get() != slot.impl() ? Optional.empty() : Optional.of(slot.owner());
    }
}
