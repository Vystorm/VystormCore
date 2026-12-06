package Vystorm.vystorm_core.screen;

import java.util.List;
import java.util.Objects;

/**
 * What a HUD dock tile shows right now (since 0.82.0): its rows, two per slot. Rows beyond the tile's height are left
 * out. An empty view hides the tile and frees its slots (for example a chat tile after its fade time).
 * {@code highlight} gives the tile the gold panel (level-ups, mentions).
 */
public record DockView(List<DockLine> lines, boolean highlight) {
    public static final DockView EMPTY = new DockView(List.of(), false);

    public DockView {
        lines = List.copyOf(Objects.requireNonNull(lines, "lines"));
    }

    public static DockView of(DockLine... lines) { return new DockView(List.of(lines), false); }

    public static DockView of(List<DockLine> lines) { return new DockView(lines, false); }

    public DockView highlighted() { return new DockView(lines, true); }

    public boolean isEmpty() { return lines.isEmpty(); }
}
