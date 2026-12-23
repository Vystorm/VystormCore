package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core.hub.internal.HubRegistry;
import Vystorm.vystorm_core.hub.internal.HubScreen;
import Vystorm.vystorm_core.hub.internal.SidebarView;
import Vystorm.vystorm_core.compat.PlatformCompat;
import Vystorm.vystorm_core.compat.InventoryCompat;
import Vystorm.vystorm_core.lang.Localization;
import Vystorm.vystorm_core.screen.ScreenInput;
import Vystorm.vystorm_core.screen.ScreenProfile;
import Vystorm.vystorm_core.screen.ScreenSession;
import Vystorm.vystorm_core.screen.ScreenSpec;
import Vystorm.vystorm_core.screen.Screens;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Chest menus of Vystorm plugins as Vystorm Screens (since 0.58.0, config {@code screens.inventories}). When a plugin
 * that depends on Core opens a chest, hopper or dispenser menu, the menu opens on the server as usual, but its window
 * packet is kept from the client ({@link ScreenPackets}) and the same inventory is shown as a screen instead. So for the
 * plugin the menu is really open: {@code getOpenInventory()} checks pass and closing sends the normal close event. A
 * click on a tile is handed to the plugin as an {@link InventoryClickEvent} on the open view; when it opens the next
 * menu, the screen follows. Combined screens apply uncancelled moves to the live inventories and Bukkit cursor. Plugins in {@code screens.inventories-exclude} keep their chests. Server thread only.
 */
public final class InventoryScreens implements Listener {
    private static InventoryScreens active;
    public static InventoryScreens active() { return active; }
    public static void install(InventoryScreens service) { active = service; }
    public static void shutdown() {
        InventoryScreens service = active;
        active = null;
        if (service == null) return;
        service.prompts.clear();
        for (TerminalSession session : List.copyOf(service.terminals.values())) session.close();
    }

    /** Bridges for menus of plugins that do not use Core (0.87.0), in the order they were added. */
    private record Bridge(Plugin owner, Vystorm.vystorm_core.screen.MenuBridge bridge) {}
    private static final List<Bridge> BRIDGES = new java.util.concurrent.CopyOnWriteArrayList<>();

    public static void addBridge(Plugin owner, Vystorm.vystorm_core.screen.MenuBridge bridge) {
        java.util.Objects.requireNonNull(owner, "owner");
        java.util.Objects.requireNonNull(bridge, "bridge");
        Bridge entry = new Bridge(owner, bridge);
        if (!BRIDGES.contains(entry)) BRIDGES.add(entry);
    }

    public static void removeBridge(Plugin owner, Vystorm.vystorm_core.screen.MenuBridge bridge) {
        BRIDGES.remove(new Bridge(owner, bridge));
    }

    /**
     * Core's general menu bridge (0.90.0, section {@code menu-bridge}): asked after every other bridge, so a plugin's
     * own bridge or a Vystorm menu add-on always goes first. Null while it is off.
     */
    private static volatile Bridge fallback;

    public static void fallbackBridge(Plugin core, Vystorm.vystorm_core.screen.MenuBridge bridge) {
        fallback = bridge == null ? null : new Bridge(core, bridge);
    }

    /** The bridged menu currently shown: the bridge that took it and the menu it saw. */
    record Bridged(Vystorm.vystorm_core.screen.MenuBridge bridge, Vystorm.vystorm_core.screen.MenuBridge.Menu menu) {}

    /** The first enabled bridge that accepts the menu, or null (no bridge, or every bridge declined or failed). */
    static Bridged bridged(Plugin owner, Player player, InventoryView view, Inventory top) {
        Bridge last = fallback;
        if (BRIDGES.isEmpty() && last == null) return null;
        Object holder = InventoryCompat.menuHolder(top);
        var menu = new Vystorm.vystorm_core.screen.MenuBridge.Menu(owner, player, view, top, holder == null ? "" : holder.getClass().getName());
        for (Bridge entry : BRIDGES) {
            if (!entry.owner().isEnabled()) continue;
            try {
                if (entry.bridge().accepts(menu)) return new Bridged(entry.bridge(), menu);
            } catch (RuntimeException | LinkageError failure) {
                Vystorm.vystorm_core.lifecycle.ProviderFailures.report("MenuBridge", entry.owner().getName(), "accepts", failure);
            }
        }
        if (last != null && last.owner().isEnabled()) {
            try {
                if (last.bridge().accepts(menu)) return new Bridged(last.bridge(), menu);
            } catch (RuntimeException | LinkageError failure) {
                Vystorm.vystorm_core.lifecycle.ProviderFailures.report("MenuBridge", last.owner().getName(), "accepts", failure);
            }
        }
        return null;
    }

    static void handedOver(Bridged bridged, Vystorm.vystorm_core.screen.MenuBridge.HandOver reason) {
        if (bridged == null) return;
        try { bridged.bridge().handedOver(bridged.menu(), reason); }
        catch (RuntimeException | LinkageError failure) {
            Vystorm.vystorm_core.lifecycle.ProviderFailures.report("MenuBridge", bridged.menu().owner().getName(), "handedOver", failure);
        }
    }

    public static void releaseOwner(Plugin owner) {
        BRIDGES.removeIf(entry -> entry.owner() == owner);
        Bridge last = fallback;
        if (last != null && last.owner() == owner) fallback = null;
        if (active == null) return;
        active.prompts.values().removeIf(t -> t.owner == owner);
        for (TerminalSession session : List.copyOf(active.terminals.values())) if (session.owner == owner) session.close();
    }

    public java.util.Optional<Inventory> terminalGrid(Plugin owner, Player player) {
        TerminalSession session = current(player);
        return session != null && session.owner == owner && session.live() ? java.util.Optional.of(session.grid) : java.util.Optional.empty();
    }
    public void refreshTerminal(Plugin owner,Player player) {
        TerminalSession session = current(player);
        if (session != null && session.owner == owner) session.guarded(session::refresh);
    }

    private static boolean container(InventoryType type) {
        return switch (type) {
            case CHEST, HOPPER, DISPENSER, DROPPER, BARREL, SHULKER_BOX -> true;
            default -> false;
        };
    }

    private final Map<UUID, TerminalSession> terminals = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, TerminalSession> prompts = new java.util.concurrent.ConcurrentHashMap<>();
    private final Plugin core;

    TerminalSession current(Player player) { return terminals.get(player.getUniqueId()); }

    void release(TerminalSession session) {
        if (terminals.remove(session.player.getUniqueId(),session)) packets.show(session.player);
    }

    void prompt(TerminalSession session) { prompts.put(session.player.getUniqueId(),session); }
    void cancelPrompt(TerminalSession session) { prompts.remove(session.player.getUniqueId(),session); }
    boolean takeReturn(TerminalSession session) {
        return prompts.remove(session.player.getUniqueId(),session) && session.owner.isEnabled() && session.player.isOnline();
    }
    boolean resumePrompt(TerminalSession session) {
        return takeReturn(session) && (session.live() || current(session.player) == null && ScreenRuntime.get().session(session.player).isEmpty());
    }

    public void openTerminal(Plugin owner, Player player, Vystorm.vystorm_core.screen.StorageTerminal spec) {
        openTerminal(owner,player,spec,new TerminalSession.Navigation());
    }

    void openTerminal(Plugin owner, Player player, Vystorm.vystorm_core.screen.StorageTerminal spec, TerminalSession.Navigation nav) {
        prompts.remove(player.getUniqueId());
        TerminalSession previous = current(player);
        if (previous != null) previous.close();
        Mirror mirror = mirrors.get(player.getUniqueId());
        if (mirror != null) leave(mirror,false);
        if (!owner.isEnabled() || !player.isOnline()) return;
        ScreenRuntime runtime = ScreenRuntime.get();
        runtime.session(player).ifPresent(ScreenSession::close);
        var config = core.getConfig();
        String name = owner.getName();
        if (!enabled() || !config.getBoolean("screens.enabled",true) || !config.getBoolean("screens.player-inventory",true)
                || runtime.classic(player) || !runtime.usablePack(player)
                || runtime.refusal(player) != null
                || config.getStringList("screens.inventories-exclude").stream().anyMatch(name::equalsIgnoreCase)
                || ScreenRuntime.listed(config.getStringList("screens.off"),name,List.of("inventory:"+name,"inventory"))
                || !packets.hide(player)) {
            spec.actions().chest(player);
            return;
        }
        TerminalSession next;
        try {
            next = new TerminalSession(this,owner,player,spec,nav);
        } catch (RuntimeException | LinkageError failure) {
            packets.show(player);
            Vystorm.vystorm_core.lifecycle.ProviderFailures.report("StorageTerminal",name,"create",failure);
            spec.actions().chest(player);
            return;
        }
        register(next);
        try {
            next.view = player.openInventory(next.grid);
            if (next.view == null) next.chest();
            else next.start();
        } catch (RuntimeException | LinkageError failure) {
            Vystorm.vystorm_core.lifecycle.ProviderFailures.report("StorageTerminal",name,"start",failure);
            next.chest();
        }
    }

    void register(TerminalSession session) {
        terminals.put(session.player.getUniqueId(),session);
    }
    private final ScreenPackets packets;
    private final Map<UUID, Mirror> mirrors = new java.util.concurrent.ConcurrentHashMap<>();   // Folia: players on many region threads
    /** Players whose next open is the real chest (fallback), so it is not caught again. */
    private final Set<UUID> passThrough = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private final class Mirror {
        final Player player;
        Inventory top;
        Plugin owner;
        ScreenSession screen;
        InventoryScreenLayout.Result result;
        int hash;
        boolean leaving;
        boolean combo;
        HubScreen hub;
        int hubRevision;
        SidebarView sidebar = SidebarView.EMPTY;
        Inventory renderedTop;
        /** List view (0.66.0): first shown row and the key of the page it belongs to. */
        int offset;
        String listKey;
        /** Set for a menu of a plugin without Core, shown through a {@link Vystorm.vystorm_core.screen.MenuBridge} (0.87.0). */
        Bridged bridged;
        Mirror(Player player) { this.player = player; }
    }

    InventoryScreens(Plugin core, ScreenPackets packets) {
        this.core = core;
        this.packets = packets;
    }

    public InventoryScreens(Plugin core) {
        this(core,new ScreenPackets());
        var stages = Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages.shared();
        var protect = Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.PROTECT;
        stages.handle(core, org.bukkit.event.entity.PlayerDeathEvent.class,
                Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.FINISH, e -> {
            TerminalSession session = current(e.getEntity());
            if (session != null) {
                if (!e.getKeepInventory()) TerminalCraftPanel.drain(session.grid,TerminalCraftPanel.cells(3),e.getDrops()::add);
                ScreenRuntime.get().close(e.getEntity(),ScreenInput.Reason.DEATH);
                session.close();
            }
        });
        stages.handle(core, InventoryClickEvent.class, protect, e -> {
            TerminalSession terminal = terminals.get(e.getWhoClicked().getUniqueId());
            if (terminal != null && e.getInventory() == terminal.grid && e != terminal.synthetic) e.setCancelled(true);
        });
        stages.handle(core, org.bukkit.event.inventory.InventoryDragEvent.class, protect, e -> {
            TerminalSession terminal = terminals.get(e.getWhoClicked().getUniqueId());
            if (terminal != null && e.getInventory() == terminal.grid) e.setCancelled(true);
        });
        Vystorm.vystorm_core.schedule.TaskGroup.of(core, "inventory-screens").timer(10L, 10L, this::tick);
    }

    /** @deprecated Inventory defaults come from the bundled config. Existing configurations require no migration. */
    @Deprecated
    public static boolean upgradeDefaults(org.bukkit.configuration.file.FileConfiguration config) {
        return false;
    }

    private boolean enabled() { return core.getConfig().getBoolean("screens.inventories", true); }

    /** Inventories that always open as the real chest (0.61.0); weak, so closed menus are forgotten. */
    private static final java.util.Set<Inventory> REAL = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    /** A menu requiring its native container UI. Call before opening it. */
    public static void keepAsChest(Inventory inventory) { if (inventory != null) synchronized (REAL) { REAL.add(inventory); } }

    static boolean keptAsChest(Inventory inventory) { synchronized (REAL) { return REAL.contains(inventory); } }

    private static final Set<Inventory> NO_SIDEBAR = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    public static void hideSidebar(Inventory inventory) { java.util.Objects.requireNonNull(inventory); synchronized (NO_SIDEBAR) { NO_SIDEBAR.add(inventory); } }

    static SidebarView sidebar(Inventory inventory, Player p) {
        boolean hidden; synchronized (NO_SIDEBAR) { hidden = NO_SIDEBAR.contains(inventory); }
        return hidden ? SidebarView.EMPTY : SidebarView.read(HubRegistry.INSTANCE,p);
    }

    private static InventoryListLayout.Spec list(Inventory inventory) { return InventoryListLayout.of(inventory); }

    /**
     * Whether a mirrored menu shows the player's inventory and hotbar below it (0.77.0). The hub always does; settings
     * lists ({@link InventoryListLayout}, the config editor) never do, because their rows are
     * values, not item slots, and the four inventory rows took most of the list's height (fixed in 0.83.1). Every other
     * mirrored chest follows {@code screens.player-inventory}.
     */
    static boolean combined(boolean hub, boolean settingsList, boolean playerInventorySetting) {
        return combined(hub, settingsList, playerInventorySetting, false);
    }

    /**
     * Same, for a menu that may be {@code bridged} (0.87.0): a menu of a plugin without Core never shows the player's
     * inventory, so Core never moves items for it; an uncancelled item-moving click opens the real chest instead.
     */
    static boolean combined(boolean hub, boolean settingsList, boolean playerInventorySetting, boolean bridged) {
        if (bridged) return false;
        if (hub) return true;
        if (settingsList) return false;
        return playerInventorySetting;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        prompts.remove(player.getUniqueId());
        TerminalSession terminal = current(player);
        if (terminal != null) {
            if (terminal.grid == event.getInventory()) return;
            terminal.physicalClose();
        }
        if (!enabled()) return;
        if (passThrough.remove(player.getUniqueId())) return;
        Inventory top = event.getInventory();
        Mirror current = mirrors.get(player.getUniqueId());
        Held held = container(top.getType()) ? held(top.getHolder()) : Held.WORLD;   // asked once: a chest copies its block state per call
        boolean menu = held != Held.WORLD;
        if (menu && keptAsChest(top)) menu = false;
        Plugin owner = menu ? opener() : null;
        Bridged bridged = null;
        if (owner != null && !mirrorable(owner)) {
            // 0.87.0: a plugin without Core; a registered bridge may still show its menu
            bridged = excluded(owner) ? null : bridged(owner, player, event.getView(), top);
            if (bridged == null) owner = null;
        } else if (owner != null && held == Held.PLAYER) owner = null;   // Core plugins: player-held windows stay chests as before
        if (owner == null) {
            if (current != null) leave(current, false);   // something else opens (a real chest): the screen gives way
            return;
        }
        if (current != null && current.screen != null && current.screen.isOpen()) {
            current.top = top;   // the plugin opened its next menu: follow it (layout() decides combo again)
            current.owner = owner;
            current.bridged = bridged;
            Vystorm.vystorm_core.schedule.TaskGroup.of(core, "inventory-screens").entity(player, () -> refresh(current, true));
            return;
        }
        if (!packets.hide(player)) return;   // no packet hook: the chest opens normally
        Mirror mirror = new Mirror(player);
        mirror.top = top;
        mirror.bridged = bridged;
        mirror.combo = combined(false, list(top) != null, core.getConfig().getBoolean("screens.player-inventory", true), bridged != null);
        mirror.owner = owner;
        mirrors.put(player.getUniqueId(), mirror);
        // the screen opens one tick later, after the server finished opening the menu
        Vystorm.vystorm_core.schedule.TaskGroup.of(core, "inventory-screens").entity(player, () -> start(mirror));
    }

    /** Who holds a chest-like window. */
    enum Held { WORLD, PLAYER, MENU }

    /**
     * Real containers in the world (blocks, double chests, minecarts, donkeys) stay chests: {@link Held#WORLD}. A window
     * a plugin made with a PLAYER as holder (Heroes' attribute window) is {@link Held#PLAYER}: since 0.87.0 it reaches
     * the menu bridges like any other plugin window (only bridges: Core plugins keep such windows as chests). The
     * player's own inventory and ender chest never get here (their types are no menu containers). Everything else,
     * also no holder, is a plugin menu.
     */
    static Held held(org.bukkit.inventory.InventoryHolder holder) {
        if (holder instanceof org.bukkit.block.BlockState || holder instanceof org.bukkit.block.DoubleChest) return Held.WORLD;
        if (holder instanceof Player) return Held.PLAYER;
        if (holder instanceof org.bukkit.entity.Entity) return Held.WORLD;
        return Held.MENU;
    }

    private void start(Mirror mirror) {
        Player player = mirror.player;
        if (!player.isOnline() || mirrors.get(player.getUniqueId()) != mirror || !isOpen(mirror)) { forget(mirror); return; }
        mirror.renderedTop = mirror.top;
        mirror.result = layout(mirror);
        mirror.hash = hash(mirror);
        ScreenSpec.Builder builder = ScreenSpec.builder("inventory:" + mirror.owner.getName(), mirror.result.layout())
                .backdrop(ScreenSpec.Backdrop.BLACK)
                .onInput((session, input) -> { mirror.screen = session; handle(mirror, input); });
        if (mirror.combo || mirror.bridged != null) builder.claim(ScreenInput.Key.SNEAK);   // bridged: sneak = shift-click
        ScreenSpec spec = builder.build();
        // 0.71.1: quiet: when the screen is refused the player keeps the chest that is already open, nothing to explain
        if (!ScreenRuntime.get().open(core, player, spec, null, false).opened()) {
            forget(mirror);
            reopenReal(player, mirror.top);   // no screen possible: show the real chest
        } else mirror.screen = ScreenRuntime.get().session(player).orElse(null);
    }

    /** The first plugin on the call stack that opened the inventory (not the server, not this class). */
    static Plugin opener() {
        return StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE).walk(frames -> frames
                .map(StackWalker.StackFrame::getDeclaringClass)
                .filter(c -> c != InventoryScreens.class)
                .map(InventoryScreens::plugin)
                .filter(java.util.Objects::nonNull)
                .findFirst().orElse(null));
    }

    private static Plugin plugin(Class<?> type) {
        try { return JavaPlugin.getProvidingPlugin(type); } catch (IllegalArgumentException | IllegalStateException | ClassCastException notPlugin) { return null; }
    }

    /** Plugins whose menus always stay chests: {@code screens.inventories-exclude} and {@code screens.off}. */
    private boolean excluded(Plugin owner) {
        List<String> exclude = core.getConfig().getStringList("screens.inventories-exclude");
        if (exclude.stream().anyMatch(name -> name.equalsIgnoreCase(owner.getName()))) return true;
        return ScreenRuntime.listed(core.getConfig().getStringList("screens.off"), owner.getName(),
                List.of("inventory:" + owner.getName(), "inventory"));
    }

    /** Core itself and every plugin that depends on Core, minus the configured exclusions. */
    private boolean mirrorable(Plugin owner) {
        if (excluded(owner)) return false;
        if (owner == core) return true;
        var description = owner.getDescription();
        return description.getDepend().stream().anyMatch(d -> d.equalsIgnoreCase(core.getName()))
                || description.getSoftDepend().stream().anyMatch(d -> d.equalsIgnoreCase(core.getName()));
    }

    private void handle(Mirror mirror, ScreenInput input) {
        switch (input) {
            case ScreenInput.Click click -> {
                if (InventoryScreenLayout.CLOSE.equals(click.widgetId())) { mirror.screen.close(); return; }
                // 0.61.0: the player asks for the real chest (to put items in, shift-click, drop)
                if (InventoryScreenLayout.CHEST.equals(click.widgetId())) {
                    if (isOpen(mirror)) { handedOver(mirror.bridged, Vystorm.vystorm_core.screen.MenuBridge.HandOver.CHEST_BUTTON); leave(mirror, true); }
                    else mirror.screen.close();
                    return;
                }
                if (!isOpen(mirror) || mirror.renderedTop != mirror.top) return;
                if (click.widgetId() != null && click.widgetId().startsWith("equipment-")) {
                    int index = Integer.parseInt(click.widgetId().substring("equipment-".length()));
                    mirror.sidebar.click(HubRegistry.INSTANCE,mirror.player,index,
                            click.right() ? org.bukkit.event.inventory.ClickType.RIGHT : org.bukkit.event.inventory.ClickType.LEFT);
                    if (isOpen(mirror)) refresh(mirror,true);
                    return;
                }
                if (mirror.hub != null && mirror.hubRevision != mirror.hub.revision()) { refresh(mirror,true); return; }
                if (mirror.hub != null && "dock-pin".equals(click.widgetId())) { mirror.hub.clickDockPin(); return; }
                if (mirror.hub != null && click.widgetId() != null && click.widgetId().startsWith("hub-body-")) {
                    mirror.hub.clickBody(Integer.parseInt(click.widgetId().substring(9)),click.right());
                    return;
                }
                int slot = InventoryScreenLayout.slotOf(click.widgetId());
                if (slot >= 0) click(mirror, slot, click.right());
            }
            case ScreenInput.Scroll scroll -> {
                InventoryListLayout.Spec spec = list(mirror.top);
                if (spec == null || mirror.screen == null) return;
                int next = InventoryListLayout.clamp(spec, Screens.of(core).profile(mirror.player), mirror.offset + scroll.delta() * 3, mirror.combo);
                if (next != mirror.offset) { mirror.offset = next; refresh(mirror, true); }
            }
            case ScreenInput.Hover hover -> {
                if (mirror.result == null || mirror.screen == null) return;
                Component hint = hover.widgetId() == null ? null : mirror.result.hints().get(hover.widgetId());
                mirror.screen.setText(InventoryScreenLayout.HINT, hint != null ? cursorHint(mirror, hint) : mirror.result.hint());
            }
            case ScreenInput.Closed closed -> {
                boolean wasLeaving = mirror.leaving;
                forget(mirror);
                // the player left the screen: close the menu on the server too (the plugin gets its close event)
                if (!wasLeaving) closeContainer(mirror.player, mirror.top);
            }
            default -> { }
        }
    }

    private void click(Mirror mirror, int raw, boolean right) {
        if (!isOpen(mirror)) { mirror.screen.close(); return; }
        if (mirror.renderedTop != mirror.top) return;
        Player player = mirror.player;
        Inventory top = mirror.top;
        InventoryView view = player.getOpenInventory();
        Bridged bridged = mirror.bridged;
        if (ContainerClick.dispatch(player, view, top, raw, right, mirror.combo, bridged != null,
                Bukkit.getPluginManager()::callEvent, () -> mirror.screen != null && mirror.screen.isOpen()
                        && mirror.top == top && player.getOpenInventory() == view && isOpen(mirror), null)) {
            handedOver(bridged, Vystorm.vystorm_core.screen.MenuBridge.HandOver.UNCANCELLED_CLICK);
            leave(mirror, true);
            return;
        }
        Vystorm.vystorm_core.schedule.TaskGroup.of(core, "inventory-screens").entity(mirror.player, () -> {
            if (mirror.screen == null || !mirror.screen.isOpen()) return;
            if (!isOpen(mirror)) mirror.screen.close();
            else refresh(mirror, true);
        });
    }

    private static ItemStack snapshot(ItemStack stack) {
        return ContainerClick.empty(stack) ? null : stack.clone();
    }

    private Component cursorHint(Mirror mirror, Component hint) {
        ItemStack cursor = mirror.player.getItemOnCursor();
        if (!mirror.combo || ContainerClick.empty(cursor)) return hint;
        return slot(-1, cursor).name().append(Component.text(" ×" + cursor.getAmount() + "  |  ")).append(hint);
    }

    /** Leaves the screen; {@code realChest}: show the menu as the real chest instead. */
    private void leave(Mirror mirror, boolean realChest) {
        mirror.leaving = true;
        packets.show(mirror.player);
        Inventory top = mirror.top;
        // closing the screen teleports the player back, and that closes the menu on the server: it comes back as a chest
        if (realChest) ChestHandOver.begin(top);
        if (mirror.screen != null && mirror.screen.isOpen()) mirror.screen.close();
        forget(mirror);
        if (realChest) reopenReal(mirror.player, top);
    }

    /**
     * Shows the menu as the real chest one tick later. Until then, and while the server closes the hidden menu to open
     * it again, the menu is in {@link ChestHandOver}: a managed menu keeps its session through that close.
     */
    private void reopenReal(Player player, Inventory top) {
        if (InventoryCompat.menuHolder(top) instanceof HubScreen hub) hub.screen(false);
        packets.show(player);
        passThrough.add(player.getUniqueId());
        ChestHandOver.begin(top);
        Vystorm.vystorm_core.schedule.TaskGroup.of(core, "inventory-screens").entity(player, () -> {
            try { ChestHandOver.show(player, top); }
            finally { passThrough.remove(player.getUniqueId()); }
        });
    }

    private void forget(Mirror mirror) {
        if (mirrors.remove(mirror.player.getUniqueId(), mirror)) packets.show(mirror.player);
    }

    /** The plugin closed its menu (for example before teleporting the player): close the screen too. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent event) {
        TerminalSession terminal = terminals.get(event.getPlayer().getUniqueId());
        if (terminal != null && terminal.grid == event.getInventory()) {
            terminal.physicalClose();
            return;
        }
        Mirror mirror = mirrors.get(event.getPlayer().getUniqueId());
        if (mirror == null || mirror.leaving) return;
        Vystorm.vystorm_core.schedule.TaskGroup.of(core, "inventory-screens").entity(mirror.player, () -> {
            if (mirrors.get(mirror.player.getUniqueId()) != mirror) return;
            if (!isOpen(mirror) && !openMenu(mirror.player)) {
                if (mirror.screen != null && mirror.screen.isOpen()) { mirror.leaving = true; mirror.screen.close(); }
                forget(mirror);
            }
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        prompts.remove(event.getPlayer().getUniqueId());
        TerminalSession terminal = current(event.getPlayer());
        if (terminal != null) terminal.close();
        Mirror mirror = mirrors.remove(event.getPlayer().getUniqueId());
        if (mirror != null) packets.show(event.getPlayer());
        passThrough.remove(event.getPlayer().getUniqueId());
    }

    /** Bukkit settles its own cursor on container close, including overflow and disconnects. Never replay a copy. */
    static void closeContainer(Player player, Inventory top) {
        if (player.isOnline() && InventoryCompat.top(player.getOpenInventory()) == top) player.closeInventory();
    }

    private boolean isOpen(Mirror mirror) {
        try { return InventoryCompat.top(mirror.player.getOpenInventory()) == mirror.top; } catch (RuntimeException failure) { return false; }
    }

    private static boolean openMenu(Player player) {
        try { return container(InventoryCompat.top(player.getOpenInventory()).getType()); } catch (RuntimeException failure) { return false; }
    }

    /** Menus that change their items over time (timers, live prices) are redrawn twice a second when something changed. */
    private void tick() {
        // Folia: this timer runs on the global region thread; each terminal and mirror is checked on its player's
        // thread (at once on Paper, Purpur and Spigot, where the main thread owns every player)
        var tasks = Vystorm.vystorm_core.schedule.TaskGroup.of(core, "inventory-screens");
        for (TerminalSession terminal : List.copyOf(terminals.values())) tasks.runFor(terminal.player, () -> terminal.guarded(terminal::poll));
        for (Mirror mirror : new ArrayList<>(mirrors.values())) {
            if (mirror.screen == null) continue;
            tasks.runFor(mirror.player, () -> {
                if (mirror.screen == null || !mirror.screen.isOpen()) return;
                if (hash(mirror) != mirror.hash || (mirror.hub != null ? mirror.hub.revision() != mirror.hubRevision
                        : !mirror.sidebar.equals(sidebar(mirror.top,mirror.player)))) refresh(mirror,true);
            });
        }
    }

    private void refresh(Mirror mirror, boolean always) {
        int now = hash(mirror);
        if (!always && now == mirror.hash && mirror.result != null) return;
        mirror.hash = now;
        mirror.renderedTop = mirror.top;
        mirror.result = layout(mirror);
        if (mirror.screen != null && mirror.screen.isOpen()) mirror.screen.setLayout(mirror.result.layout());
    }

    private int hash(Mirror mirror) {
        int hash = Arrays.hashCode(mirror.top.getContents());
        if (!mirror.combo) return hash;
        return 31 * (31 * hash + Arrays.hashCode(mirror.player.getInventory().getStorageContents()))
                + java.util.Objects.hashCode(mirror.player.getItemOnCursor());
    }

    private InventoryScreenLayout.Result layout(Mirror mirror) {
        Player player = mirror.player;
        mirror.hub = InventoryCompat.menuHolder(mirror.top) instanceof HubScreen hub ? hub : null;
        mirror.combo = combined(mirror.hub != null, list(mirror.top) != null, core.getConfig().getBoolean("screens.player-inventory",true), mirror.bridged != null);
        mirror.sidebar = mirror.hub == null && mirror.bridged == null ? sidebar(mirror.top,player) : SidebarView.EMPTY;
        var profile = Screens.of(core).profile(player);
        return InventoryScreenLayout.withSidebar(body(mirror, profile),mirror.sidebar,profile);
    }

    private InventoryScreenLayout.Result body(Mirror mirror, ScreenProfile profile) {
        Player player = mirror.player;
        List<InventoryScreenLayout.Slot> bottom = new ArrayList<>();
        if (mirror.combo) for (int i = 0; i < 36; i++)
            bottom.add(slot(mirror.top.getSize() + i, player.getInventory().getItem(ContainerClick.playerSlot(i))));
        ItemStack cursor = mirror.combo ? snapshot(player.getItemOnCursor()) : null;
        if (mirror.hub != null) {
            mirror.hub.screen(true);
            mirror.hubRevision = mirror.hub.revision();
            double pixel;
            try { pixel = ScreenProfiles.layoutPixelStep(core, player, ScreenRuntime.hideHudEnabled()) * ScreenRuntime.PIXEL; }
            catch (RuntimeException | LinkageError unknown) { pixel = 0; }
            return HubInventoryLayout.draw(mirror.hub,player,profile,bottom,cursor,pixel);
        }
        InventoryListLayout.Spec spec = list(mirror.top);
        if (spec != null) {
            var lang = Localization.get().core();
            if (!spec.key().equals(mirror.listKey)) { mirror.offset = 0; mirror.listKey = spec.key(); }   // another page: from the top
            mirror.offset = InventoryListLayout.clamp(spec, profile, mirror.offset, mirror.combo);
            return InventoryListLayout.layout(title(player), spec, profile, mirror.offset, lang.component(player, "menu.screen.close"),
                    lang.component(player, "screen.inventory.chest"), lang.component(player, "screen.inventory.chest-hint"),
                    (from, to, total) -> lang.component(player, "screen.list.position", "from", from, "to", to, "total", total),
                    position -> cursorHint(mirror, lang.component(player, "screen.inventory.list-hint", "position", net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(position))), bottom, cursor);
        }
        mirror.listKey = null;
        ItemStack[] contents = mirror.top.getContents();
        List<InventoryScreenLayout.Slot> slots = new ArrayList<>();
        for (int i = 0; i < contents.length; i++) slots.add(mirror.bridged == null ? slot(i, contents[i]) : bridgedSlot(mirror.bridged, i, contents[i]));
        int columns = switch (mirror.top.getType()) { case HOPPER -> 5; case DISPENSER, DROPPER -> 3; default -> 9; };
        var lang = Localization.get().core();
        Component title = mirror.bridged == null ? title(player) : bridgedTitle(mirror.bridged, title(player));
        if (mirror.combo) return InventoryScreenLayout.combo(title, slots, columns, bottom, profile,
                lang.component(player, "menu.screen.close"), cursorHint(mirror, lang.component(player, "screen.inventory.combo-hint")),
                lang.component(player, "screen.inventory.chest"), lang.component(player, "screen.inventory.chest-hint"), cursor);
        return InventoryScreenLayout.layout(title, slots, columns, profile, lang.component(player, "menu.screen.close"),
                lang.component(player, hintKey(mirror.bridged != null)), lang.component(player, "screen.inventory.chest"), lang.component(player, "screen.inventory.chest-hint"));
    }

    /**
     * Footer line of a chest mirror. 0.87.0: a bridged menu claims sneak as the shift key of its clicks (shops sell a
     * stack on shift-click), so sneaking does not leave it; its line says so instead of "sneak or Close: leave".
     */
    static String hintKey(boolean bridged) { return bridged ? "screen.inventory.bridged-hint" : "screen.inventory.hint"; }

    private static Component title(Player player) {
        // InventoryView changed from a class to an interface. Resolve the common Paper method on the running API.
        try { return (Component) InventoryView.class.getMethod("title").invoke(player.getOpenInventory()); }
        catch (ReflectiveOperationException unavailable) { return Component.translatable("container.chest"); }
    }

    static InventoryScreenLayout.Slot slot(int index, ItemStack item) {
        if (item == null || item.getType().isAir()) return new InventoryScreenLayout.Slot(index, null, Component.empty(), List.of(), 0, false);
        ItemMeta meta = item.getItemMeta();
        Component name = meta == null ? null : PlatformCompat.displayName(meta);
        List<Component> lore = meta == null ? null : PlatformCompat.lore(meta);
        boolean filler = isPane(item.getType()) && (name == null || InventoryScreenLayout.plain(name).isBlank());
        if (name == null) name = Component.translatable(PlatformCompat.translationKey(item.getType()));
        return new InventoryScreenLayout.Slot(index, item, name, lore, item.getAmount(), filler);
    }

    /** A slot of a bridged menu: Core's tile, then the bridge's change; a failing bridge keeps Core's tile. */
    static InventoryScreenLayout.Slot bridgedSlot(Bridged bridged, int index, ItemStack item) {
        return bridgedTile(bridged, index, item, slot(index, item));
    }

    /** The bridge's change of Core's tile {@code slot}; pure, so it is testable without a server. */
    static InventoryScreenLayout.Slot bridgedTile(Bridged bridged, int index, ItemStack item, InventoryScreenLayout.Slot slot) {
        if (slot.icon() == null) return slot;
        try {
            var tile = new Vystorm.vystorm_core.screen.MenuBridge.Tile(slot.name(), slot.lore(), slot.filler());
            tile = bridged.bridge().tile(bridged.menu(), index, item, tile);
            if (tile == null) return slot;
            return new InventoryScreenLayout.Slot(index, slot.icon(), tile.name(), tile.lore(), slot.amount(), tile.hidden());
        } catch (RuntimeException | LinkageError failure) {
            Vystorm.vystorm_core.lifecycle.ProviderFailures.report("MenuBridge", bridged.menu().owner().getName(), "tile", failure);
            return slot;
        }
    }

    static Component bridgedTitle(Bridged bridged, Component title) {
        try {
            Component changed = bridged.bridge().title(bridged.menu(), title);
            return changed == null ? title : changed;
        } catch (RuntimeException | LinkageError failure) {
            Vystorm.vystorm_core.lifecycle.ProviderFailures.report("MenuBridge", bridged.menu().owner().getName(), "title", failure);
            return title;
        }
    }

    static boolean isPane(Material type) { return type == Material.GLASS_PANE || type.name().endsWith("_STAINED_GLASS_PANE"); }
}
