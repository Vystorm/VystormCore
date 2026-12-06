package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core.screen.DockSide;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * One player's dock layout (since 0.82.0): pinned tiles in order with their side, and tiles pinned by default that the
 * player removed. Stored as text in the player's Core settings: {@code R|plugin:id,L|plugin:id,-|plugin:id}. Unknown
 * or broken entries are skipped. Pure.
 */
public final class DockPins {
    static final int MAX_ENTRIES = 64;
    private static final String KEY = "[a-z0-9._-]+:[a-z0-9._-]+";

    public record Pin(String key, DockSide side) {}

    private final List<Pin> pins = new ArrayList<>();
    private final Set<String> removed = new LinkedHashSet<>();

    public static DockPins parse(String text) {
        DockPins out = new DockPins();
        if (text == null || text.isBlank()) return out;
        for (String token : text.split(",")) {
            int bar = token.indexOf('|');
            if (bar != 1) continue;
            String key = token.substring(2).trim();
            if (!key.matches(KEY)) continue;
            switch (token.charAt(0)) {
                case 'R' -> out.add(new Pin(key, DockSide.RIGHT));
                case 'L' -> out.add(new Pin(key, DockSide.LEFT));
                case '-' -> { if (out.find(key) < 0) out.removed.add(key); }
                default -> { }
            }
        }
        return out;
    }

    private void add(Pin pin) {
        if (find(pin.key()) >= 0 || removed.contains(pin.key())) return;
        pins.add(pin);
    }

    public String encode() {
        List<String> tokens = new ArrayList<>();
        for (Pin pin : pins) tokens.add((pin.side() == DockSide.LEFT ? "L|" : "R|") + pin.key());
        for (String key : removed) tokens.add("-|" + key);
        return String.join(",", tokens.subList(0, Math.min(tokens.size(), MAX_ENTRIES)));
    }

    private int find(String key) {
        for (int i = 0; i < pins.size(); i++) if (pins.get(i).key().equals(key)) return i;
        return -1;
    }

    public boolean pinned(String key, boolean byDefault) {
        return find(key) >= 0 || (byDefault && !removed.contains(key));
    }

    /** The side the tile is shown on: the player's choice, else {@code preferred}. */
    public DockSide side(String key, DockSide preferred) {
        int i = find(key);
        return i >= 0 ? pins.get(i).side() : preferred;
    }

    /** Pins at the end of the side (or keeps the place when already pinned there). */
    public void pin(String key, DockSide side) {
        removed.remove(key);
        int i = find(key);
        if (i >= 0) { pins.set(i, new Pin(key, side)); return; }
        pins.add(new Pin(key, side));
    }

    public void unpin(String key, boolean byDefault) {
        int i = find(key);
        if (i >= 0) pins.remove(i);
        if (byDefault) removed.add(key);
    }

    /** Explicit pins in order. */
    public List<Pin> pins() { return List.copyOf(pins); }

    public boolean removed(String key) { return removed.contains(key); }
}
