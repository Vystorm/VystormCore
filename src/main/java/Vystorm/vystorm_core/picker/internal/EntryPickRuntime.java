package Vystorm.vystorm_core.picker.internal;

import Vystorm.vystorm_core._parsersDebuggerEtc.debugger.DebugMessages;
import Vystorm.vystorm_core.compat.registry.RegistryEntry;
import Vystorm.vystorm_core.compat.registry.RegistryKind;
import Vystorm.vystorm_core.compat.registry.internal.RegistryService;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelOpenResult;
import Vystorm.vystorm_core.panel.PanelSpec;
import Vystorm.vystorm_core.panel.Panels;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.VystormPanelCloseEvent;
import Vystorm.vystorm_core.panel.internal.PanelOpener;
import Vystorm.vystorm_core.panel.internal.PanelRegistry;
import Vystorm.vystorm_core.picker.EntryPick;
import Vystorm.vystorm_core.picker.PickEnd;
import Vystorm.vystorm_core.picker.PickFlow;
import Vystorm.vystorm_core.picker.PickReturn;
import Vystorm.vystorm_core.picker.PickedEntry;
import Vystorm.vystorm_core.screen.ScreenInput;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/**
 * Runs Core's item and registry pickers (0.74.0, capabilities {@code item-picker} and {@code registry-picker}): one
 * flow per player across all pickers, the Core panel {@code vystorm_core:entry-pick} (client mod, Vystorm Screen, or
 * Core's own chest), the same end rules as the player picker (only a choice and Back take the player back to the
 * calling menu), Recent and Favourites kept in the player's own data. Server thread. Core-internal.
 */
public final class EntryPickRuntime implements Listener {
    public static final String PANEL = "entry-pick";

    final PickerRuntime rt;
    final Plugin core;
    private final Map<UUID, EntryPickFlow> flows = new java.util.concurrent.ConcurrentHashMap<>();   // Folia: players pick on their own region threads
    private final Map<String, EntryPickModel.Tab> categories = new HashMap<>();
    private int tokens;
    private org.bukkit.scheduler.BukkitTask timer;

    EntryPickRuntime(PickerRuntime rt) {
        this.rt = rt;
        this.core = rt.core;
    }

    void start() {
        Panels.of(core).register(PANEL, PanelSpec.builder(PickerRuntime.lang().ref("pickers.entry.title"))
                .access(p -> flows.containsKey(p.getUniqueId()))
                .render(ctx -> EntryPickPanel.render(this, ctx))
                .fallback(this::openChest)
                .build());
        Bukkit.getPluginManager().registerEvents(this, core);
        timer = Vystorm.vystorm_core.schedule.TaskGroup.of(core, "pickers").timer(20L, 20L, this::tick);
    }

    void shutdown() {
        for (EntryPickFlow f : List.copyOf(flows.values())) end(f, PickEnd.OWNER_DISABLED, true);
        HandlerList.unregisterAll(this);
        if (timer != null) {
            try { timer.cancel(); } catch (RuntimeException ignored) { }
        }
    }

    void release(Plugin owner) {
        for (EntryPickFlow f : List.copyOf(flows.values())) if (f.owner == owner) end(f, PickEnd.OWNER_DISABLED, true);
    }

    public EntryPickFlow flow(Player viewer) { return viewer == null ? null : flows.get(viewer.getUniqueId()); }

    Optional<PickFlow> active(Player viewer) { return Optional.ofNullable(flow(viewer)); }

    boolean cancel(Player viewer) {
        EntryPickFlow f = flow(viewer);
        return f != null && end(f, PickEnd.CANCELLED_BY_PLUGIN, true);
    }

    // ------------------------------------------------------------------ start

    Result open(PanelAction from, EntryPick pick) {
        Player viewer = from.player();
        if (!rt.available()) return Result.error(PickerRuntime.lang().plain(viewer, "pickers.switched-off"));
        PickReturn back = PickReturn.panel(from);
        Plugin owner = back.owner().orElse(core);
        from.closeAndThen(p -> rt.later(p, () -> { if (p.isOnline()) open(owner, p, pick, back); }));
        return Result.ok();
    }

    PickFlow open(Plugin owner, Player viewer, EntryPick pick, PickReturn back) {
        if (!Bukkit.isPrimaryThread()) throw new IllegalStateException("Pickers require the server thread");
        java.util.Objects.requireNonNull(owner, "owner");
        java.util.Objects.requireNonNull(viewer, "viewer");
        java.util.Objects.requireNonNull(pick, "pick");
        PickReturn to = back == null ? PickReturn.none() : back;
        // one flow per player across every picker: a player pick or a world pick ends first
        rt.cancelOthers(viewer);
        EntryPickFlow old = flows.get(viewer.getUniqueId());
        if (old != null) {
            end(old, old.handingOver ? PickEnd.DONE : PickEnd.REPLACED, !old.handingOver);
            EntryPickFlow nested = flows.get(viewer.getUniqueId());
            if (nested != null) return nested;
        }
        List<ItemStack> held = pick.kind() == RegistryKind.ITEM && pick.fromInventory() ? allowed(held(viewer), EntryPickRuntime::heldEntry, pick.filter()) : List.of();
        EntryPickModel model = model(viewer, pick, held);
        EntryPickFlow flow = new EntryPickFlow(owner, viewer, pick, to, model, held, "e" + (++tokens), System.currentTimeMillis(),
                f -> end(f, PickEnd.CANCELLED_BY_PLUGIN, true));
        if (!rt.available() || !owner.isEnabled()) {
            PickerRuntime.lang().send(viewer, "pickers.switched-off");
            flow.ended = true;
            flow.end = PickEnd.INTERRUPTED;
            return flow;
        }
        flows.put(viewer.getUniqueId(), flow);
        PickerRuntime.forgetScreenHistory(viewer);
        PanelRegistry.Registered reg = PanelRegistry.find(Panels.of(core).id(PANEL)).orElse(null);
        PanelOpenResult result = reg == null ? PanelOpenResult.NONE : PanelOpener.open(viewer, reg, flow.token);
        if (flow.ended) return flow;
        switch (result) {
            case NATIVE -> flow.route = PlayerPickFlow.Route.NATIVE;
            case DIALOG -> flow.route = PlayerPickFlow.Route.SCREEN;
            case FALLBACK -> { if (flow.route != PlayerPickFlow.Route.CHEST) end(flow, PickEnd.INTERRUPTED, false); }
            default -> end(flow, PickEnd.INTERRUPTED, false);
        }
        return flow;
    }

    EntryPickModel model(Player viewer, EntryPick pick, List<ItemStack> held) {
        RegistryKind kind = pick.kind();
        List<RegistryEntry> all = new ArrayList<>();
        ItemStack forItem = pick.forItem();
        for (RegistryEntry e : RegistryService.get().list(kind)) {
            try {
                if (!pick.filter().test(e)) continue;
            } catch (RuntimeException failure) {
                DebugMessages.low("[Pickers] Filter of a pick failed: " + failure);
                continue;
            }
            if (kind == RegistryKind.ENCHANTMENT && forItem != null && !applies(e.id(), forItem)) continue;
            all.add(e);
        }
        List<RegistryEntry> heldEntries = new ArrayList<>();
        for (ItemStack s : held) heldEntries.add(heldEntry(s));
        Function<String, EntryPickModel.Tab> category = kind == RegistryKind.ITEM ? this::category : id -> EntryPickModel.Tab.OTHER;
        return new EntryPickModel(kind, all, category, heldEntries, pick.maxAmount(), pick.maxLevel(),
                read(viewer, "recent", kind), read(viewer, "favourites", kind));
    }

    /** The registry entry of an inventory stack (its item id). */
    static RegistryEntry heldEntry(ItemStack s) {
        return RegistryService.get().get(RegistryKind.ITEM, s.getType().getKey().toString())
                .orElseGet(() -> new RegistryEntry(RegistryKind.ITEM, s.getType().getKey().toString(), s.getType().name(), null, s.getType().getKey().toString(), 0));
    }

    /**
     * The inventory stacks the pick's filter lets through (0.74.0 fix: "My inventory" of a block picker listed a
     * pickaxe). A filter that throws drops the stack, as for the list.
     */
    static List<ItemStack> allowed(List<ItemStack> held, Function<ItemStack, RegistryEntry> entry, java.util.function.Predicate<RegistryEntry> filter) {
        List<ItemStack> out = new ArrayList<>(held.size());
        for (ItemStack s : held) {
            try {
                if (filter.test(entry.apply(s))) out.add(s);
            } catch (RuntimeException failure) {
                DebugMessages.low("[Pickers] Filter of a pick failed: " + failure);
            }
        }
        return out;
    }

    /** Copies of the distinct stacks in the player's inventory (at most 36), for "My inventory". */
    static List<ItemStack> held(Player viewer) {
        List<ItemStack> out = new ArrayList<>();
        try {
            for (ItemStack s : viewer.getInventory().getContents()) {
                if (s == null || s.getType().isAir() || s.getAmount() <= 0) continue;
                if (out.stream().anyMatch(o -> o.isSimilar(s))) continue;
                ItemStack copy = s.clone();
                copy.setAmount(1);
                out.add(copy);
                if (out.size() >= 36) break;
            }
        } catch (RuntimeException | LinkageError noInventory) {
            return List.of();
        }
        return out;
    }

    /** Items: the tab an item belongs to (blocks, tools and combat, food, other); cached per id. */
    EntryPickModel.Tab category(String id) {
        return categories.computeIfAbsent(id, key -> {
            Material m = Material.matchMaterial(key);
            if (m == null) return EntryPickModel.Tab.OTHER;
            try {
                if (m.isEdible()) return EntryPickModel.Tab.FOOD;
                if (m.getMaxDurability() > 0) return EntryPickModel.Tab.TOOLS;
                if (m.isBlock()) return EntryPickModel.Tab.BLOCKS;
            } catch (RuntimeException | LinkageError unknown) {
                return EntryPickModel.Tab.OTHER;
            }
            return EntryPickModel.Tab.OTHER;
        });
    }

    /** Whether the enchantment applies to the item (the server's own rule, called by reflection: the class shape differs). */
    static boolean applies(String enchantmentId, ItemStack item) {
        try {
            NamespacedKey key = NamespacedKey.fromString(enchantmentId);
            Object enchantment = key == null ? null : org.bukkit.Registry.ENCHANTMENT.get(key);
            if (enchantment == null) return false;
            Object ok = enchantment.getClass().getMethod("canEnchantItem", ItemStack.class).invoke(enchantment, item);
            return ok instanceof Boolean b && b;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unknown) {
            return true;   // unknown: offer it, the plugin's own apply decides
        }
    }

    // ------------------------------------------------------------------ memory (Recent, Favourites)

    NamespacedKey memoryKey(String what, RegistryKind kind) {
        return new NamespacedKey(core, "pick-" + what + "-" + kind.name().toLowerCase(java.util.Locale.ROOT).replace('_', '-'));
    }

    List<String> read(Player viewer, String what, RegistryKind kind) {
        try {
            String raw = viewer.getPersistentDataContainer().get(memoryKey(what, kind), PersistentDataType.STRING);
            return raw == null || raw.isBlank() ? List.of() : List.of(raw.split(","));
        } catch (RuntimeException | LinkageError none) {
            return List.of();
        }
    }

    void save(EntryPickFlow flow) {
        try {
            PersistentDataContainer pdc = flow.viewer.getPersistentDataContainer();
            RegistryKind kind = flow.pick.kind();
            pdc.set(memoryKey("recent", kind), PersistentDataType.STRING, String.join(",", flow.model.recent()));
            pdc.set(memoryKey("favourites", kind), PersistentDataType.STRING, String.join(",", flow.model.favourites()));
        } catch (RuntimeException | LinkageError noData) {
            DebugMessages.low("[Pickers] Recent/favourites not saved: " + noData);
        }
    }

    // ------------------------------------------------------------------ choosing

    /**
     * The hand-over: the plugin's handler with the chosen entry and value. Ok ends the flow with {@link PickEnd#DONE}
     * (the entry moves to Recent); an error keeps the picker open with the message; a throwing handler ends it.
     */
    Result finish(EntryPickFlow flow) {
        Player viewer = flow.viewer;
        EntryPickModel m = flow.model;
        EntryPickModel.Choice c = m.chosen();
        if (c == null) return Result.error(PickerRuntime.lang().plain(viewer, "pickers.entry.none-chosen"));
        RegistryKind kind = flow.pick.kind();
        ItemStack item = null;
        if (kind == RegistryKind.ITEM) {
            if (c.heldIndex() >= 0 && c.heldIndex() < flow.heldStacks.size()) item = flow.heldStacks.get(c.heldIndex()).clone();
            else {
                Material mat = Material.matchMaterial(c.entry().id());
                if (mat == null) return Result.error(PickerRuntime.lang().plain(viewer, "pickers.entry.gone"));
                item = new ItemStack(mat);
            }
        }
        PickedEntry picked = new PickedEntry(c.entry(), item, kind == RegistryKind.ITEM ? m.amount() : 0, m.hasLevel() ? m.level() : 0,
                m.hasDuration() ? m.seconds() : 0, flow.back.session());
        Result r;
        flow.handingOver = true;
        try {
            r = flow.pick.onPick().picked(viewer, picked);
        } catch (RuntimeException failure) {
            flow.handingOver = false;
            DebugMessages.high("[Pickers] Pick handler of " + flow.owner.getName() + " failed", failure);
            end(flow, PickEnd.DONE, false);
            return Result.error(PickerRuntime.lang().plain(viewer, "panel.failed"));
        }
        flow.handingOver = false;
        if (r == null || r.isPending()) r = Result.ok();
        if (!r.success()) {
            flow.error = r.message().isEmpty() ? null : r.message();
            return r;
        }
        if (c.heldIndex() < 0) m.used(c.entry().id());
        save(flow);
        end(flow, PickEnd.DONE, false);
        return r;
    }

    // ------------------------------------------------------------------ ends

    boolean end(EntryPickFlow flow, PickEnd end, boolean closeUi) {
        if (flow.ended) return false;
        flow.ended = true;
        flow.end = end;
        flows.remove(flow.viewer.getUniqueId(), flow);
        if (closeUi) closeUi(flow);
        EntryPick.EndHandler onEnd = flow.pick.onEnd();
        if (onEnd != null) {
            try { onEnd.ended(flow.viewer, end); }
            catch (RuntimeException failure) { DebugMessages.high("[Pickers] onEnd of " + flow.owner.getName() + " failed", failure); }
        }
        if (end == PickEnd.TIMEOUT && flow.viewer.isOnline()) PickerRuntime.lang().send(flow.viewer, "pickers.entry.timed-out");
        return true;
    }

    private void closeUi(EntryPickFlow flow) {
        Player p = flow.viewer;
        if (!p.isOnline()) return;
        try {
            switch (flow.route) {
                case NATIVE -> Panels.of(core).close(p, PANEL);
                case SCREEN -> {
                    var runtime = Vystorm.vystorm_core.screen.internal.ScreenRuntime.get();
                    runtime.session(p).filter(s -> s.spec().id().equals("panel:" + Panels.of(core).id(PANEL))).ifPresent(s -> runtime.close(p, ScreenInput.Reason.PLUGIN));
                }
                case CHEST -> { if (flow.chest != null && flow.chest.showing()) p.closeInventory(); }
                case NONE -> { }
            }
        } catch (RuntimeException | LinkageError failure) {
            DebugMessages.low("[Pickers] Picker of " + p.getName() + " not closed: " + failure);
        }
    }

    /** After a choice or Back: back to the calling menu two ticks later, unless another menu is open by then. */
    void returnLater(EntryPickFlow flow, Result result) {
        rt.later(flow.viewer, () -> {
            Player p = flow.viewer;
            if (!p.isOnline()) return;
            if (flows.containsKey(p.getUniqueId()) || rt.flow(p) != null || WorldPickRuntime.picking(p) || PickerRuntime.otherMenuOpen(p)) {
                PickReturn.none().go(p, result);
                return;
            }
            PickerRuntime.forgetScreenHistory(p);
            flow.back.go(p, result);
        });
    }

    void touch(EntryPickFlow flow) { flow.lastActivity = System.currentTimeMillis(); }

    /** The picker's screen closed (forwarded by the player picker's screen hook). */
    void screenClosed(Player player, String panelId, String arg, ScreenInput.Reason reason) {
        if (!panelId.equals(Panels.of(core).id(PANEL))) return;
        EntryPickFlow flow = flow(player);
        if (flow == null || flow.ended || !flow.token.equals(arg) || flow.route != PlayerPickFlow.Route.SCREEN) return;
        PickEnd end = PickerRuntime.endForScreen(reason);
        end(flow, end, false);
        if (end == PickEnd.BACK) returnLater(flow, null);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPanelClose(VystormPanelCloseEvent event) {
        if (!event.panelId().equals(Panels.of(core).id(PANEL))) return;
        EntryPickFlow flow = flow(event.getPlayer());
        if (flow == null || flow.ended || flow.route != PlayerPickFlow.Route.NATIVE || flow.nativeSession != event.session()) return;
        PickEnd end = PickerRuntime.endForPanel(event.reason());
        end(flow, end, false);
        if (end == PickEnd.BACK) returnLater(flow, null);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPanelOpen(Vystorm.vystorm_core.panel.VystormPanelOpenEvent event) {
        if (!event.panelId().equals(Panels.of(core).id(PANEL))) return;
        EntryPickFlow flow = flow(event.getPlayer());
        if (flow != null && !flow.ended) flow.nativeSession = event.session();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onTeleport(org.bukkit.event.player.PlayerTeleportEvent event) {
        EntryPickFlow flow = flow(event.getPlayer());
        if (flow != null) flow.teleportedAt = System.currentTimeMillis();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        EntryPickFlow flow = flow(event.getPlayer());
        if (flow != null) end(flow, PickEnd.QUIT, false);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        EntryPickFlow flow = flow(event.getEntity());
        if (flow != null) end(flow, PickEnd.INTERRUPTED, true);
    }

    /** The picker's chest closed without Core closing it (same rules as the player picker's chest). */
    void chestClosed(EntryPickFlow flow, String reasonName) {
        if (flow.ended) return;
        if (reasonName == null) {
            boolean teleported = System.currentTimeMillis() - flow.teleportedAt < 1000;
            // Folia: on the player's thread; after a quit the same check runs as the retired callback (QUIT).
            Runnable decide = () -> {
                if (flow.ended) return;
                PickEnd end = !flow.viewer.isOnline() ? PickEnd.QUIT : teleported || flow.viewer.isDead() ? PickEnd.INTERRUPTED : PickEnd.BACK;
                end(flow, end, false);
                if (end == PickEnd.BACK) returnLater(flow, null);
            };
            Vystorm.vystorm_core.schedule.TaskGroup.of(core, "pickers").entityLater(flow.viewer, -1, decide, decide);
            return;
        }
        PickEnd end = PickerRuntime.endForChest(reasonName);
        end(flow, end, false);
        if (end == PickEnd.BACK) returnLater(flow, null);
    }

    private void tick() {
        long now = System.currentTimeMillis();
        for (EntryPickFlow f : List.copyOf(flows.values()))
            if (now - f.lastActivity > f.pick.timeout().toMillis() * (f.prompting ? 3 : 1))
                // Folia: this timer runs on the global region thread; the pick ends on the player's thread
                Vystorm.vystorm_core.schedule.TaskGroup.of(core, "pickers").runFor(f.viewer, () -> { if (!f.ended) end(f, PickEnd.TIMEOUT, true); });
    }

    /** The panel's fallback: Core's own chest. */
    void openChest(Player viewer) {
        EntryPickFlow flow = flow(viewer);
        if (flow == null || flow.ended) return;
        EntryPickChest chest = new EntryPickChest(this, flow);
        flow.chest = chest;
        flow.route = PlayerPickFlow.Route.CHEST;
        if (!chest.open()) {
            flow.route = PlayerPickFlow.Route.NONE;
            PickerRuntime.lang().send(viewer, "panel.unavailable");
            end(flow, PickEnd.INTERRUPTED, false);
        }
    }

    static Lang lang() { return PickerRuntime.lang(); }

    /** Only tests: run this flow as the player's one flow. */
    void track(EntryPickFlow flow) { flows.put(flow.viewer.getUniqueId(), flow); }
}
