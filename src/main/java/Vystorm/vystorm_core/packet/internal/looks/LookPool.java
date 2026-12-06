package Vystorm.vystorm_core.packet.internal.looks;

import Vystorm.vystorm_core.packet.looks.*;
import Vystorm.vystorm_core.packet.view.WireStates;
import java.util.*;
import java.util.function.Consumer;

/** Server-thread allocator. All on-disk reservations count, including absent plugins. */
public final class LookPool {
    public record State(LookFamily family, String text, int wire, int fallback) {}
    /**
     * A whole block type reserved for one shaped look: properties ({@code facing=east,...}) to {wire id, wire id its
     * real blocks are shown as}.
     */
    public record Carrier(LookShape shape, String type, Map<String, int[]> states) {
        public Carrier { states = Collections.unmodifiableMap(new TreeMap<>(states)); }
        int defaultWire() { return states.values().iterator().next()[0]; }
    }
    private final Map<String, State> states = new TreeMap<>();
    private final Map<String, Carrier> carriers = new LinkedHashMap<>();
    private final Map<String, LookStore.Reservation> reservations;
    private final Set<String> used = new HashSet<>();
    private final Set<String> usedTypes = new HashSet<>();
    private final Set<Object> warned = new HashSet<>();
    private final LookStore store;
    private final Consumer<String> warning;

    public LookPool(List<State> catalog, WireStates wires, LookStore store, Consumer<String> warning) {
        this(catalog, List.of(), wires, store, warning);
    }

    public LookPool(List<State> catalog, List<Carrier> shapes, WireStates wires, LookStore store, Consumer<String> warning) {
        this.store = store;
        this.warning = warning;
        for (State s : catalog) {
            if (s.wire < 0 || s.wire >= wires.size() || s.fallback < 0 || s.fallback >= wires.size())
                throw new IllegalArgumentException("Invalid wire id for " + s.text);
            states.put(s.text, s);
        }
        for (Carrier c : shapes == null ? List.<Carrier>of() : shapes) {
            for (int[] ids : c.states().values())
                if (ids[0] < 0 || ids[0] >= wires.size() || ids[1] < 0 || ids[1] >= wires.size())
                    throw new IllegalArgumentException("Invalid wire id for " + c.type());
            carriers.put(c.type(), c);
        }
        reservations = store.load();
        for (var r : reservations.values()) {
            if (r.shape() != null) {
                if (!usedTypes.add(r.state())) throw new IllegalStateException("Duplicate reserved carrier " + r.state());
            } else {
                if (!used.add(r.state())) throw new IllegalStateException("Duplicate reserved state " + r.state());
                usedTypes.add(type(r.state()));
            }
        }
    }

    static String type(String state) {
        int open = state.indexOf('[');
        return open < 0 ? state : state.substring(0, open);
    }
    private static boolean shapeCarrierState(String state) {
        String t = type(state);
        return LookCatalog.shapeCarrier(t.startsWith("minecraft:") ? t.substring("minecraft:".length()) : t);
    }

    int fallback(BlockLook look) { return states.get(look.blockState()).fallback(); }

    Collection<State> states() { return Collections.unmodifiableCollection(states.values()); }

    Carrier carrier(String type) { return carriers.get(type); }

    public Optional<BlockLook> claim(String key, LookFamily family) {
        var existing = reservations.get(key);
        if (existing != null) {
            State s = existing.shape() != null ? null : states.get(existing.state());
            if (existing.family() != family || s == null || s.family != family || s.wire == s.fallback) return Optional.empty();
            return Optional.of(new BlockLook(key, family, s.wire, s.text));
        }
        for (State s : states.values()) {
            if (s.family != family || s.wire == s.fallback || used.contains(s.text)) continue;
            // Whole carrier types stay free for shaped looks.
            if (shapeCarrierState(s.text)) continue;
            var next = new TreeMap<>(reservations);
            next.put(key, new LookStore.Reservation(family, s.text));
            store.save(next);
            reservations.put(key, next.get(key));
            used.add(s.text);
            usedTypes.add(type(s.text));
            return Optional.of(new BlockLook(key, family, s.wire, s.text));
        }
        if (warned.add(family)) warning.accept("Block looks: no free states in " + family);
        return Optional.empty();
    }

    /** Reserves a whole carrier type of the shape for this key (stable across restarts), or empty when none is free. */
    public Optional<Carrier> claimShaped(String key, LookShape shape) {
        var existing = reservations.get(key);
        if (existing != null) {
            Carrier c = existing.shape() == shape ? carriers.get(existing.state()) : null;
            return Optional.ofNullable(c);
        }
        for (Carrier c : carriers.values()) {
            if (c.shape() != shape || usedTypes.contains(c.type())) continue;
            var next = new TreeMap<>(reservations);
            next.put(key, new LookStore.Reservation(null, c.type(), shape));
            store.save(next);
            reservations.put(key, next.get(key));
            usedTypes.add(c.type());
            return Optional.of(c);
        }
        if (warned.add(shape)) warning.accept("Block looks: no free carrier for " + shape);
        return Optional.empty();
    }

    public int free(LookFamily family) {
        return (int) states.values().stream().filter(s -> s.family == family && s.wire != s.fallback && !used.contains(s.text)
                && !shapeCarrierState(s.text)).count();
    }

    public int free(LookShape shape) {
        return (int) carriers.values().stream().filter(c -> c.shape() == shape && !usedTypes.contains(c.type())).count();
    }

    public int capacity(LookShape shape) {
        return (int) carriers.values().stream().filter(c -> c.shape() == shape).count();
    }
}
