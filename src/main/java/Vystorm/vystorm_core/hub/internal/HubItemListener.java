package Vystorm.vystorm_core.hub.internal;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._uiMethods.settings.*;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.Plugin;
import static Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.*;

public final class HubItemListener {
    private final Plugin core;
    private final API api;
    private final HubItem item;
    private final Set<UUID> pending = java.util.concurrent.ConcurrentHashMap.newKeySet();   // Folia: players on many region threads
    HubItemListener(Plugin core, API api) {
        this.core = core;
        this.api = api;
        item = new HubItem(core, api);
    }
    public static void start(Plugin core, API api) {
        var listener = new HubItemListener(core, api);
        listener.install();
    }

    public static void reload(Plugin core, API api) {
        var item = new HubItem(core, api);
        Bukkit.getOnlinePlayers().forEach(item::sync);
    }

    public static void stop() {
        HubItemSuppression.get().syncWith(null);
        HubItemSuppression.get().clear();
        for (Player p : Bukkit.getOnlinePlayers()) {
            var top = Vystorm.vystorm_core.compat.InventoryCompat.top(p.getOpenInventory());
            if (Vystorm.vystorm_core.compat.InventoryCompat.menuHolder(top) instanceof HubScreen) p.closeInventory();
            if (HubItem.marked(p.getItemOnCursor())) p.setItemOnCursor(null);
            HubItem.reconcile(p.getInventory(),-1,HubItem::marked,() -> null);
        }
    }

    private void later(Player player, Runnable action) {
        Vystorm.vystorm_core.schedule.TaskGroup.of(core, "hub").entity(player, () -> { if (player.isOnline()) action.run(); });
    }

    private boolean screenOwnsClick(Player player) {
        try {
            return Vystorm.vystorm_core.screen.internal.ScreenRuntime.get().stopsWorldAction(player,false);
        } catch (IllegalStateException screensOffline) {
            return false;
        }
    }

    /** Clicking the item in an open inventory (E): the menu hub with the inventory and the plugins' tabs. */
    private void open(Player player) { openLater(player, true); }

    /**
     * Using the item in the world: the main menu, the same as /vmenu (owner 2026-12-15: "das buch sollte ohne inventar
     * geschichten vmenu öffnen"). 0.88.1; the hub stays one click away in the inventory and at /vmenu hub.
     */
    private void home(Player player) { openLater(player, false); }

    private void openLater(Player player, boolean hub) {
        UUID id = player.getUniqueId();
        if (!pending.add(id)) return;
        Vystorm.vystorm_core.schedule.TaskGroup.of(core, "hub").entity(player, () -> {
            pending.remove(id);
            if (!player.isOnline()) return;
            if (hub) {
                // the click came from the player's own inventory (E), which the client opens without telling the server: close
                // it first, or it stayed open in front of the hub screen (26.3, 0.88.1)
                try { player.closeInventory(); } catch (RuntimeException ignored) { }
                api.gui().hub().open(player, null);
            }
            else Vystorm.vystorm_core.commands.Menu.openHome(player);
        });
    }

    static boolean blockClick(ClickType type, boolean current, boolean cursor, boolean swapSource) {
        return current || cursor || swapSource && (type == ClickType.NUMBER_KEY || type == ClickType.SWAP_OFFHAND);
    }

    private void click(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        boolean current = HubItem.marked(e.getCurrentItem());
        int key = e.getHotbarButton();
        boolean swap = key >= 0 && key < 9 && HubItem.marked(p.getInventory().getItem(key))
                || e.getClick() == ClickType.SWAP_OFFHAND && HubItem.marked(p.getInventory().getItemInOffHand());
        if (!blockClick(e.getClick(), current, HubItem.marked(e.getCursor()), swap)) return;
        e.setCancelled(true);
        if (current && (e.getClick() == ClickType.LEFT || e.getClick() == ClickType.RIGHT)) open(p);
        else later(p, () -> item.sync(p));
    }

    void registerHandlers() {
        var stages = api.priority().stages();
        stages.handle(core, InventoryClickEvent.class, PROTECT, true, this::click);
        stages.handle(core, InventoryDragEvent.class, PROTECT, e -> {
            if (HubItem.marked(e.getOldCursor()) || e.getNewItems().values().stream().anyMatch(HubItem::marked)) e.setCancelled(true);
        });
        stages.handle(core, PlayerDropItemEvent.class, PROTECT, e -> {
            if (HubItem.marked(e.getItemDrop().getItemStack())) e.setCancelled(true);
        });
        stages.handle(core, PlayerSwapHandItemsEvent.class, PROTECT, e -> {
            if (HubItem.marked(e.getMainHandItem()) || HubItem.marked(e.getOffHandItem())) e.setCancelled(true);
        });
        stages.handle(core, PlayerInteractEvent.class, PROTECT, true, e -> {
            if (HubItem.marked(e.getItem()) && (e.getAction() == Action.RIGHT_CLICK_AIR || e.getAction() == Action.RIGHT_CLICK_BLOCK)) {
                e.setCancelled(true);
                if (!screenOwnsClick(e.getPlayer())) home(e.getPlayer());
            }
        });
        stages.handle(core, PlayerInteractEntityEvent.class, PROTECT, this::interactEntity);
        stages.handle(core, PlayerInteractAtEntityEvent.class, PROTECT, this::interactEntity);
        stages.handle(core, PlayerArmorStandManipulateEvent.class, PROTECT, e -> {
            if (HubItem.marked(e.getPlayerItem())) e.setCancelled(true);
        });
        stages.handle(core, PlayerDeathEvent.class, FINISH, e -> e.getDrops().removeIf(HubItem::marked));
        stages.handle(core, PlayerJoinEvent.class, FINISH, e -> later(e.getPlayer(), () -> item.sync(e.getPlayer())));
        stages.handle(core, PlayerRespawnEvent.class, FINISH, e -> later(e.getPlayer(), () -> item.sync(e.getPlayer())));
        stages.handle(core, PlayerGameModeChangeEvent.class, FINISH, e -> later(e.getPlayer(), () -> item.sync(e.getPlayer())));
    }

    private void interactEntity(PlayerInteractEntityEvent e) {
        var inv = e.getPlayer().getInventory();
        if (HubItem.marked(e.getHand() == EquipmentSlot.HAND ? inv.getItemInMainHand() : inv.getItemInOffHand())) {
            e.setCancelled(true);
            if (!screenOwnsClick(e.getPlayer())) home(e.getPlayer());
        }
    }

    private void install() {
        core.getServer().getPluginManager().registerEvents(new HubChestFallback(core), core);
        registerHandlers();
        core.getServer().getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler void quit(PlayerQuitEvent e) { HubItemSuppression.get().forget(e.getPlayer().getUniqueId()); }
            @org.bukkit.event.EventHandler void disable(org.bukkit.event.server.PluginDisableEvent e) {
                if (e.getPlugin() != core) HubItemSuppression.get().releaseAll(e.getPlugin());
            }
        }, core);
        HubItemSuppression.get().syncWith(item::sync);
        Bukkit.getOnlinePlayers().forEach(item::sync);
        var prefs = api.settings().prefs();
        var lang = api.lang().core();
        api.settings().register(core, SettingsSection.player("hub-item", lang.ref("hub.title"), lang.ref("hub.hint"), List.of(
                Setting.toggle("enabled", lang.ref("hub.toggle"), lang.ref("hub.hint"), p -> prefs.bool(core,p,"hub-item",true),
                        (p,v) -> { prefs.setBool(core,p,"hub-item",v); item.sync(p); return null; }),
                Setting.number("slot", lang.ref("hub.slot"), lang.ref("hub.hint"), 1, 9, 1, p -> (double)item.slot(p)+1,
                        (p,v) -> { prefs.setNumber(core,p,"hub-slot",v-1); item.sync(p); return null; }))));
        Vystorm.vystorm_core.schedule.TaskGroup hubTasks = Vystorm.vystorm_core.schedule.TaskGroup.of(core, "hub");
        hubTasks.timer(10L, 10L, () -> hubTasks.eachPlayer(HubChestFallback::poll));
        // Creative inventory packets can replace a stack without a normal pickup/place gesture.
        hubTasks.timer(20L, 20L, () -> hubTasks.eachPlayer(p -> {
            if (p.getGameMode() == org.bukkit.GameMode.CREATIVE) item.sync(p); }));
        HubPack.register(core, api);
    }
}
