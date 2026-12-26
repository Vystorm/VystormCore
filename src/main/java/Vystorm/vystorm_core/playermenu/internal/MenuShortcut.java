package Vystorm.vystorm_core.playermenu.internal;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;

/**
 * Core menu shortcut (since 0.57.0): hold sneak and left-click twice into the air within {@link #DOUBLE_MILLIS} → the main menu.
 * Not while a Vystorm screen is open; config {@code menu.sneak-click-shortcut} (off by default since 0.65.1).
 * <p>0.65.1: clicks on blocks no longer count. A held button that mines or breaks block after block while sneaking
 * (sneak-building, creative breaking every 6 ticks, instant-break blocks in survival) sent a block click every 250 to
 * 300 ms and opened the menu in the middle of building. One click that reaches the server twice (arm swing plus
 * another signal) counts once.
 */
public final class MenuShortcut implements Listener {
    static final long DOUBLE_MILLIS = 250;
    /** Two signals closer than this are one click (0.65.1); a human double click is slower. */
    static final long SAME_CLICK_MILLIS = 80;

    private final LongSupplier clock;
    private final BooleanSupplier enabled;
    private final Predicate<Player> blocked;
    private final java.util.function.Consumer<Player> open;
    private final Map<UUID, Long> lastLeft = new java.util.concurrent.ConcurrentHashMap<>();   // Folia: players on many region threads

    public MenuShortcut(LongSupplier clock, BooleanSupplier enabled, Predicate<Player> blocked) {
        this(clock, enabled, blocked, MenuShortcut::openHome);
    }

    /** {@code open} opens the main menu for a player who may use it (Core: what {@code /vmenu} opens). */
    public MenuShortcut(LongSupplier clock, BooleanSupplier enabled, Predicate<Player> blocked, java.util.function.Consumer<Player> open) {
        this.clock = clock;
        this.enabled = enabled;
        this.blocked = blocked;
        this.open = open;
    }

    /**
     * 0.91.0: the click goes through Core's event stages ({@link EventStage#ACT}: the shortcut consumes the click) and
     * so shows up in the {@code event-order} of Core's config.yml. Clicks into the air arrive cancelled, so cancelled events count.
     */
    public void registerStages(org.bukkit.plugin.Plugin core, EventStages stages) {
        stages.handle(core, PlayerInteractEvent.class, EventStage.ACT, true, this::onClick);
    }

    /** Opens what {@code /vmenu} opens, through Core itself (0.91.0; before, a {@code /menu} command another plugin could own). */
    static void openHome(Player player) {
        if (player.hasPermission("vystorm_core.menu")) Vystorm.vystorm_core.commands.Menu.openHome(player);
    }

    /** A left click while sneaking; returns true for the second click of a fast pair (consumes the pair). */
    boolean leftClick(UUID player) {
        long now = clock.getAsLong();
        Long before = lastLeft.get(player);
        if (before != null && now - before < SAME_CLICK_MILLIS) return false;
        lastLeft.put(player, now);
        if (before != null && now - before <= DOUBLE_MILLIS) {
            lastLeft.remove(player);
            return true;
        }
        return false;
    }

    void forget(UUID player) { lastLeft.remove(player); }

    /** Only clicks into the air count (0.65.1): a click on a block is building or mining. */
    static boolean counts(Action action) { return action == Action.LEFT_CLICK_AIR; }

    public void onClick(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        if (!counts(event.getAction())) return;
        Player player = event.getPlayer();
        if (!player.isSneaking() || !enabled.getAsBoolean() || blocked.test(player)) return;
        if (!leftClick(player.getUniqueId())) return;
        if (!player.hasPermission("vystorm_core.menu")) return;
        event.setCancelled(true);
        open.accept(player);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) { forget(event.getPlayer().getUniqueId()); }
}
