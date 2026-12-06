package Vystorm.vystorm_core.screen;

import Vystorm.vystorm_core.screen.internal.DockRuntime;
import java.util.Objects;
import java.util.function.Function;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * The HUD dock (since 0.82.0, capability {@code hud-dock}): a column of tiles at the right edge of the screen (default)
 * and one at the left edge below a target view. Plugins register tiles; players pin and remove them in the hub menu
 * (pin/X at the top right of the plugin's tab, or Core's HUD tab), so they keep a live view of quests, chat, skills ...
 * while playing. Tiles stack in pin order; a tile can span several slots; tiles that do not fit are left out. The
 * layout is saved per player. Like the HUD window it is drawn by the Core resource pack in the GUI layer (shader packs
 * included); without the pack nothing extra shows. Core redraws a tile only after {@link #update} (or every
 * {@link DockTile#refreshTicks}) and sends the HUD only when its text changed, so nothing flickers. Server thread only.
 *
 * <pre>{@code
 * Dock dock = api.gui().dock().of(this);
 * dock.register(DockTile.of("tracker", Component.text("Quests"), 2).inHubTab("quests"),
 *         player -> DockView.of(DockLine.text("Find the cave", DockColor.GOLD).right("2/5", DockColor.MUTED),
 *                 DockLine.progress(0.4, DockColor.GREEN, "40 %")));
 * dock.update(player, "tracker");   // after the progress changed
 * }</pre>
 * <p>Preferred access: {@code api.gui().dock()}.
 */
public final class Dock {
    private final Plugin owner;

    private Dock(Plugin owner) { this.owner = Objects.requireNonNull(owner, "owner"); }

    public static Dock of(Plugin owner) { return new Dock(owner); }

    /** Registers or replaces a tile; returns its full key {@code <plugin>:<id>}. {@code render} runs on the server thread. */
    public String register(DockTile tile, Function<Player, DockView> render) { return DockRuntime.get().register(owner, tile, render); }

    /** Removes one of this plugin's tiles from every dock (pins are kept for when it comes back). */
    public boolean unregister(String id) { return DockRuntime.get().unregister(owner, id); }

    /** Redraws the tile for this player on the next HUD tick (sent only when its text changed). */
    public void update(Player player, String id) { DockRuntime.get().update(owner, player, id); }

    /** Redraws the tile for everyone who has it pinned. */
    public void updateAll(String id) { DockRuntime.get().updateAll(owner, id); }

    /** Whether the player shows the tile ({@code id} local to this plugin or a full key). */
    public boolean pinned(Player player, String id) { return DockRuntime.get().pinned(player, DockRuntime.key(owner, id)); }

    /** Pins the tile for the player on its preferred side (saved). */
    public void pin(Player player, String id) { DockRuntime.get().pin(player, DockRuntime.key(owner, id)); }

    /** Removes the tile from the player's dock (saved). */
    public void unpin(Player player, String id) { DockRuntime.get().unpin(player, DockRuntime.key(owner, id)); }

    /** Shows the target view at the top left for {@code ticks} ticks (0 = until {@link #clearTarget}); the last call wins. */
    public void target(Player player, DockTarget target, int ticks) { DockRuntime.get().target(owner, player, target, ticks); }

    /** {@link #target(Player, DockTarget, int)} with the entity's name, head or spawn egg, health and armour. */
    public void target(Player player, org.bukkit.entity.LivingEntity entity, int ticks) {
        DockRuntime.get().target(owner, player, DockRuntime.targetOf(entity), ticks);
    }

    /** Hides the target view if this plugin shows it. */
    public void clearTarget(Player player) { DockRuntime.get().clearTarget(owner, player); }

    /** Whether this player's client draws the dock (Core pack applied). */
    public boolean visible(Player player) { return DockRuntime.get().visible(player); }
}
