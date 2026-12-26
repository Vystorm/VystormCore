package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import Vystorm.vystorm_core.screen.ScreenInput;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;

/** Bukkit events → {@link ScreenRuntime} (since 0.57.0). Does nothing for players without an open screen. */
public final class ScreenListener implements Listener {
    private ScreenRuntime runtime() { return ScreenRuntime.get(); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void move(PlayerMoveEvent e) {
        if (e.getTo() == null || !runtime().hasSession(e.getPlayer())) return;
        if (e.getFrom().getYaw() == e.getTo().getYaw() && e.getFrom().getPitch() == e.getTo().getPitch()) return;
        runtime().onRotate(e.getPlayer(), e.getTo().getYaw(), e.getTo().getPitch());
    }

    /**
     * 0.91.0: the shared events go through Core's event stages and show up in the {@code event-order} of Core's config.yml: a player
     * with an open screen cannot touch the world ({@code PROTECT}, also for clicks another plugin cancelled, as the old
     * LOWEST handlers); damage, death and teleports only close the screen ({@code OBSERVE}, as MONITOR before).
     */
    public void registerStages(org.bukkit.plugin.Plugin core, EventStages stages) {
        stages.handle(core, PlayerInteractEntityEvent.class, EventStage.PROTECT, true, this::interact);
        stages.handle(core, EntityDamageByEntityEvent.class, EventStage.PROTECT, true, this::attack);
        stages.handle(core, EntityDamageEvent.class, EventStage.OBSERVE, this::damage);
        stages.handle(core, PlayerDeathEvent.class, EventStage.OBSERVE, true, this::death);
        stages.handle(core, PlayerTeleportEvent.class, EventStage.OBSERVE, this::teleport);
    }

    public void interact(PlayerInteractEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) { if (runtime().hasSession(e.getPlayer())) e.setCancelled(true); return; }
        if (runtime().onClick(e.getPlayer(), e.getRightClicked(), true)) e.setCancelled(true);
    }

    public void attack(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Player p && runtime().hasSession(p)) {
            e.setCancelled(true);
            runtime().onClick(p, e.getEntity(), false);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void swing(PlayerAnimationEvent e) {
        if (e.getAnimationType() == PlayerAnimationType.ARM_SWING) runtime().onSwing(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void scroll(PlayerItemHeldEvent e) {
        if (!runtime().hasSession(e.getPlayer())) return;
        e.setCancelled(true);
        // 0.66.2: the real number of notches (a fast spin jumps several slots), added up per tick in the runtime
        runtime().onWheel(e.getPlayer(), e.getPreviousSlot(), e.getNewSlot());
    }

    /**
     * Sneak closes the screen or reaches a screen that claims it; the event itself is never cancelled (0.73.1). Paper
     * and Purpur 26.x store the client's input before they ask plugins and skip only {@code setShiftKeyDown} when the
     * toggle is cancelled, and fire the event only when the stored shift differs. A cancelled release (shift let go
     * while a screen was open, e.g. a menu opened by sneak + click) left the server sneaking for good: every later right
     * click became a sneak click (the item used instead of the block, sneak-click menus of plugins), and other players
     * saw the player crouch until he pressed shift again. A cancelled press left the opposite: the client sneaks, the
     * server does not. The mount of a screen is held by {@link #dismount}, not by this event. Stays LOWEST: a sneak
     * that opens a screen in a later handler (the options of a world pick) must not close it again here.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void sneak(PlayerToggleSneakEvent e) {
        runtime().onSneak(e.getPlayer(), e.isSneaking());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void dismount(EntityDismountEvent e) {
        if (e.getEntity() instanceof Player p && runtime().holdsMount(p, e.getDismounted())) e.setCancelled(true);
    }

    public void damage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p) runtime().onDamage(p);
    }

    public void death(PlayerDeathEvent e) { runtime().close(e.getEntity(), ScreenInput.Reason.DEATH); }

    public void teleport(PlayerTeleportEvent e) {
        if (runtime().hasSession(e.getPlayer()) && e.getCause() != PlayerTeleportEvent.TeleportCause.DISMOUNT)
            runtime().close(e.getPlayer(), ScreenInput.Reason.TELEPORT);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void world(PlayerChangedWorldEvent e) { runtime().close(e.getPlayer(), ScreenInput.Reason.WORLD); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void quit(PlayerQuitEvent e) { runtime().close(e.getPlayer(), ScreenInput.Reason.QUIT); }

    /**
     * 0.71.1: first of all join handlers, so the state checked is the one loaded from the player file, before any other
     * plugin (a vanish plugin) sets its own at join.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void join(org.bukkit.event.player.PlayerJoinEvent e) { runtime().onJoin(e.getPlayer()); }

    /** 0.71.1: switching to spectator closes the screen first (the change itself comes after this event). */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void gameMode(org.bukkit.event.player.PlayerGameModeChangeEvent e) { runtime().onGameMode(e.getPlayer(), e.getNewGameMode()); }

    /** 0.71.1: a player lost an invisibility effect: checked a moment later for invisibility an older Core left behind. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void effect(org.bukkit.event.entity.EntityPotionEffectEvent e) {
        if (!(e.getEntity() instanceof Player player) || e.getNewEffect() != null) return;
        if (org.bukkit.potion.PotionEffectType.INVISIBILITY.equals(e.getModifiedType())) runtime().recheckInvisible(player);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void load(EntitiesLoadEvent e) { runtime().sweep(e.getEntities()); }
}
