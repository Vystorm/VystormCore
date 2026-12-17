package Vystorm.vystorm_core.offer;

import java.util.List;
import java.util.Objects;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/**
 * A player gathered something through a plugin without a countable {@code BlockBreakEvent}: timber (CustomTrees),
 * one-click harvest (Vystorm Farms), picked fruit and similar. Plugins that reward work (Skills XP, quest objectives)
 * listen to it, so such work counts once, like blocks broken by hand.
 *
 * <p><b>Exactly once.</b> Fire it only for blocks that no plain {@code BlockBreakEvent} reported. Blocks broken with
 * {@code Player#breakBlock} (Vystorm Veins) already count through their own break event: no GatherEvent for them. A
 * made-up break event that only asks protection plugins must be marked with {@link GatherProbe}.
 *
 * <p>Fired after the work really happened (it cannot be cancelled), on the server thread, through
 * {@code api.offers().gathered(..)}. One event may stand for several blocks of the same material. Never fired for
 * machine work without a player or for admin bulk edits.
 *
 * @since 0.88.2
 */
public final class GatherEvent extends Event {
    /** What kind of gathering it was. Values may be added in later versions. */
    public enum Kind {
        /** Ores and stone. */
        MINE,
        /** Logs and wood (timber). */
        CHOP,
        /** Dirt, sand, gravel and similar. */
        DIG,
        /** Ripe crops, berries, fruit and other plants. */
        HARVEST,
        /** Anything else. */
        OTHER
    }

    private static final HandlerList HANDLERS = new HandlerList();
    private final Player player;
    private final Kind kind;
    private final Material material;
    private final int amount;
    private final List<Location> blocks;
    private final String source;

    /**
     * @param amount at least 1; used only when {@code blocks} is empty
     * @param blocks the gathered block positions, or empty when the work was not about whole blocks (picked fruit)
     */
    public GatherEvent(Player player, Kind kind, Material material, int amount, List<Location> blocks, String source) {
        this.player = Objects.requireNonNull(player, "player");
        this.kind = Objects.requireNonNull(kind, "kind");
        this.material = Objects.requireNonNull(material, "material");
        this.blocks = blocks == null ? List.of() : List.copyOf(blocks);
        this.amount = this.blocks.isEmpty() ? amount : this.blocks.size();
        if (this.amount < 1) throw new IllegalArgumentException("amount must be at least 1");
        this.source = source == null ? "" : source;
    }

    public Player player() { return player; }

    public Kind kind() { return kind; }

    /** The block that was gathered (e.g. {@code IRON_ORE}, {@code OAK_LOG}, {@code WHEAT}), or the picked item. */
    public Material material() { return material; }

    /** How many, at least 1; the number of {@link #blocks()} unless that list is empty. */
    public int amount() { return amount; }

    /**
     * Positions of the gathered blocks, so a listener can leave out blocks a player placed. The blocks are already
     * gone (or reset) when the event fires. Empty when the plugin gathered no whole blocks. Do not change the
     * locations.
     */
    public List<Location> blocks() { return blocks; }

    /** Name of the plugin that gathered (e.g. {@code CustomTrees}). */
    public String source() { return source; }

    @Override public HandlerList getHandlers() { return HANDLERS; }

    public static HandlerList getHandlerList() { return HANDLERS; }
}
