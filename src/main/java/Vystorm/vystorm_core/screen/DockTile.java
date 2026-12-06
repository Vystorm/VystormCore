package Vystorm.vystorm_core.screen;

import net.kyori.adventure.text.Component;

/**
 * A tile a plugin offers for the HUD dock (since 0.82.0). Players pin it in the hub menu (the pin/X control at the top
 * right of the tab named by {@link #hubTab}, or Core's "HUD" tab that lists every tile).
 *
 * @param id            local id, {@code [a-z0-9._-]+}; the full key is {@code <plugin>:<id>}
 * @param title         name in the hub's HUD tab (may be translatable)
 * @param side          side a new pin goes to; players can move it
 * @param slots         height in dock slots (1..8); one slot holds two text rows
 * @param hubTab        local id of the owner's hub tab that shows the pin control, or null
 * @param pinnedByDefault shown until the player removes it
 * @param refreshTicks  Core redraws the tile this often (0 = only on {@link Dock#update})
 */
public record DockTile(String id, Component title, DockSide side, int slots, String hubTab, boolean pinnedByDefault, int refreshTicks) {
    public static final int MAX_SLOTS = 8;

    public DockTile {
        if (id == null || !id.matches("[a-z0-9._-]+")) throw new IllegalArgumentException("Invalid dock tile id: " + id);
        title = title == null ? Component.text(id) : title;
        side = side == null ? DockSide.RIGHT : side;
        if (slots < 1 || slots > MAX_SLOTS) throw new IllegalArgumentException("Dock tile slots must be 1.." + MAX_SLOTS + ": " + slots);
        if (hubTab != null && !hubTab.matches("[a-z0-9._-]+(:[a-z0-9._-]+)?")) throw new IllegalArgumentException("Invalid hub tab id: " + hubTab);
        refreshTicks = Math.max(0, refreshTicks);
    }

    /** A right-side tile of {@code slots} slots, not pinned by default, redrawn on {@link Dock#update} only. */
    public static DockTile of(String id, Component title, int slots) {
        return new DockTile(id, title, DockSide.RIGHT, slots, null, false, 0);
    }

    public DockTile onSide(DockSide side) { return new DockTile(id, title, side, slots, hubTab, pinnedByDefault, refreshTicks); }

    public DockTile inHubTab(String tab) { return new DockTile(id, title, side, slots, tab, pinnedByDefault, refreshTicks); }

    public DockTile pinned() { return new DockTile(id, title, side, slots, hubTab, true, refreshTicks); }

    public DockTile refreshEvery(int ticks) { return new DockTile(id, title, side, slots, hubTab, pinnedByDefault, ticks); }
}
