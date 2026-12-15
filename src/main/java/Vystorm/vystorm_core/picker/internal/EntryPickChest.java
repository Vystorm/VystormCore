package Vystorm.vystorm_core.picker.internal;

import Vystorm.vystorm_core._parsersDebuggerEtc.debugger.DebugMessages;
import Vystorm.vystorm_core._uiMethods.autoGui.GuiCallbacks;
import Vystorm.vystorm_core.compat.PlatformCompat;
import Vystorm.vystorm_core.compat.registry.RegistryEntry;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.picker.PickEnd;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * Core's own chest for the item and registry picker (0.74.0), when no screen and no client mod can show the panel
 * (Spigot, Paper 1.20.6, no pack): 45 entries per page, then a control row. Click an entry to choose it, shift-click
 * to star it; the row: previous page, tab, search (dialog or chat prompt), less, the chosen entry (click = choose),
 * more, duration (effects) or favourite, back, next page. Item tiles are the items themselves, so the client names them
 * in the player's language; other tiles carry the name as a translatable component (English on Spigot). Core-internal.
 */
final class EntryPickChest {
    static final int SIZE = 54, PREV = 45, TAB = 46, SEARCH = 47, LESS = 48, CHOSEN = 49, MORE = 50, EXTRA = 51, BACK = 52, NEXT = 53;

    private final EntryPickRuntime rt;
    private final EntryPickFlow flow;
    private final Map<Integer, String> entryKeys = new HashMap<>();
    private Inventory inventory;
    private boolean busy;
    private boolean switching;

    EntryPickChest(EntryPickRuntime rt, EntryPickFlow flow) {
        this.rt = rt;
        this.flow = flow;
    }

    boolean showing() {
        try { return inventory != null && Vystorm.vystorm_core.compat.InventoryCompat.top(flow.viewer.getOpenInventory()) == inventory; }
        catch (RuntimeException | LinkageError unknown) { return inventory != null; }
    }

    boolean open() {
        Player viewer = flow.viewer;
        String title = PickerRuntime.plain(viewer, flow.pick.title());
        if (title.length() > 48) title = title.substring(0, 47) + "…";
        try {
            inventory = Vystorm.vystorm_core.main.getApi().gui().createInventory(rt.core, null, viewer.getUniqueId(), SIZE, title, new GuiCallbacks() {
                @Override public void click(InventoryClickEvent event) { onClick(event); }
                @Override public void close(InventoryCloseEvent event) { onClose(event); }
            });
        } catch (RuntimeException failure) {
            DebugMessages.high("[Pickers] Chest could not be created", failure);
            return false;
        }
        fill();
        switching = true;
        try { viewer.openInventory(inventory); } finally { switching = false; }
        return true;
    }

    /** What the chest shows, as a plain plan (tests read it without a server). */
    record Tile(int slot, String item, Component name, List<Component> lore, boolean glint, String entryKey) {}

    static List<Tile> plan(EntryPickFlow flow, Lang lang, Player viewer) {
        EntryPickModel m = flow.model;
        List<Tile> out = new ArrayList<>();
        m.page(m.page(), EntryPickModel.CHEST_PAGE);
        List<EntryPickModel.Choice> page = m.pageOf(EntryPickModel.CHEST_PAGE);
        String chosen = m.chosen() == null ? null : m.chosen().key();
        for (int i = 0; i < page.size(); i++) {
            EntryPickModel.Choice c = page.get(i);
            RegistryEntry e = c.entry();
            List<Component> lore = new ArrayList<>();
            lore.add(Component.text(e.id(), NamedTextColor.DARK_GRAY));
            if (c.heldIndex() < 0 && m.favourite(e.id())) lore.add(lang.component(viewer, "pickers.entry.favourite-remove"));
            lore.add(lang.component(viewer, "pickers.entry.chest-entry-hint"));
            Component name = m.kind() == Vystorm.vystorm_core.compat.registry.RegistryKind.ITEM && c.heldIndex() < 0 ? null : label(e);
            out.add(new Tile(i, e.icon(), name, lore, c.key().equals(chosen), c.key()));
        }
        int pages = m.pages(EntryPickModel.CHEST_PAGE);
        if (m.page() > 0) out.add(new Tile(PREV, "minecraft:arrow", lang.component(viewer, "pickers.previous"), List.of(), false, null));
        if (m.page() < pages - 1) out.add(new Tile(NEXT, "minecraft:arrow", lang.component(viewer, "pickers.next"), List.of(), false, null));
        out.add(new Tile(TAB, "minecraft:book", lang.component(viewer, "pickers.entry.tab." + m.tab().name().toLowerCase(java.util.Locale.ROOT), "count",
                m.tab() == EntryPickModel.Tab.RECENT ? m.recent().size() : m.favourites().size()),
                List.of(lang.component(viewer, "pickers.entry.chest-tab-hint")), false, null));
        List<Component> searchLore = new ArrayList<>();
        if (!m.query().isEmpty()) searchLore.add(Component.text("\"" + m.query() + "\"", NamedTextColor.YELLOW));
        searchLore.add(lang.component(viewer, "pickers.entry.chest-search-hint"));
        out.add(new Tile(SEARCH, "minecraft:name_tag", lang.component(viewer, "pickers.entry.search-label"), searchLore, false, null));
        out.add(new Tile(BACK, "minecraft:barrier", lang.component(viewer, "pickers.entry.back"), List.of(), false, null));
        EntryPickModel.Choice c = m.chosen();
        if (c == null) {
            out.add(new Tile(CHOSEN, "minecraft:gray_stained_glass_pane", lang.component(viewer, "pickers.entry.none-chosen"), List.of(), false, null));
            return out;
        }
        List<Component> value = new ArrayList<>();
        value.add(Component.text(c.entry().id(), NamedTextColor.DARK_GRAY));
        if (m.amountField()) value.add(lang.component(viewer, "pickers.entry.amount").append(Component.text(": " + m.amount(), NamedTextColor.GOLD)));
        if (m.levelField()) value.add(lang.component(viewer, "pickers.entry.level").append(Component.text(": " + m.level() + " / " + m.maxLevel(), NamedTextColor.GOLD)));
        if (m.hasDuration()) value.add(lang.component(viewer, "pickers.entry.duration").append(Component.text(": ")).append(component(EntryPickPanel.durationLabel(lang, viewer, m.seconds()))));
        if (flow.error != null) value.add(PickerRuntime.component(viewer, flow.error).color(NamedTextColor.RED));
        value.add(lang.component(viewer, "pickers.entry.chest-choose-hint"));
        Component chooseName = (m.amountField() ? lang.component(viewer, "pickers.entry.choose-amount", "amount", m.amount()) : lang.component(viewer, "pickers.entry.choose"))
                .append(Component.text(": ")).append(label(c.entry()));
        out.add(new Tile(CHOSEN, c.entry().icon(), chooseName, value, true, null));
        if (m.hasAmount() || m.hasLevel()) {
            List<Component> hint = List.of(lang.component(viewer, "pickers.entry.chest-value-hint"));
            out.add(new Tile(LESS, "minecraft:red_stained_glass_pane", Component.text("−", NamedTextColor.RED), hint, false, null));
            out.add(new Tile(MORE, "minecraft:lime_stained_glass_pane", Component.text("+", NamedTextColor.GREEN), hint, false, null));
        }
        if (m.hasDuration()) out.add(new Tile(EXTRA, "minecraft:clock", lang.component(viewer, "pickers.entry.duration").append(Component.text(": "))
                .append(component(EntryPickPanel.durationLabel(lang, viewer, m.seconds()))), List.of(lang.component(viewer, "pickers.entry.chest-duration-hint")), false, null));
        else if (c.heldIndex() < 0) out.add(new Tile(EXTRA, "minecraft:nether_star",
                lang.component(viewer, m.favourite(c.entry().id()) ? "pickers.entry.favourite-remove" : "pickers.entry.favourite-add"), List.of(), false, null));
        return out;
    }

    static Component component(Object o) { return o instanceof Component c ? c : Component.text(String.valueOf(o)); }

    /** The entry's name for the player's client: translatable with the English fallback (Spigot shows the English name). */
    static Component label(RegistryEntry e) {
        Component name = e.translationKey() == null ? Component.text(e.name()) : Component.translatable(e.translationKey(), e.name());
        return name.colorIfAbsent(NamedTextColor.WHITE).decoration(TextDecoration.ITALIC, false);
    }

    private void fill() {
        Player viewer = flow.viewer;
        inventory.clear();
        entryKeys.clear();
        for (Tile t : plan(flow, PickerRuntime.lang(), viewer)) {
            inventory.setItem(t.slot(), item(t, viewer));
            if (t.entryKey() != null) entryKeys.put(t.slot(), t.entryKey());
        }
    }

    private ItemStack item(Tile t, Player viewer) {
        ItemStack stack;
        String key = t.entryKey();
        if (key != null && key.startsWith("h")) {
            int index = Integer.parseInt(key.substring(1));
            stack = index < flow.heldStacks.size() ? flow.heldStacks.get(index).clone() : new ItemStack(Material.BARRIER);
        } else {
            Material mat = Material.matchMaterial(t.item());
            stack = new ItemStack(mat == null || !mat.isItem() ? Material.PAPER : mat);
        }
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            if (t.name() != null) PlatformCompat.displayName(meta, t.name().decoration(TextDecoration.ITALIC, false));
            List<Component> lore = new ArrayList<>();
            if (key != null && key.startsWith("h") && PlatformCompat.lore(meta) != null) lore.addAll(PlatformCompat.lore(meta));
            for (Component l : t.lore()) lore.add(l.colorIfAbsent(NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
            PlatformCompat.lore(meta, lore);
            if (t.glint()) {
                try { meta.setEnchantmentGlintOverride(true); } catch (RuntimeException | LinkageError olderApi) { }
            }
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private void onClick(InventoryClickEvent event) {
        event.setCancelled(true);
        if (busy || flow.ended || event.getClickedInventory() != inventory) return;
        int slot = event.getRawSlot();
        ClickType type = event.getClick();
        busy = true;
        Vystorm.vystorm_core.schedule.TaskGroup.of(rt.core, "pickers").entity(flow.viewer, () -> {
            busy = false;
            if (!flow.ended && showing()) run(slot, type);
        });
    }

    private void run(int slot, ClickType type) {
        rt.touch(flow);
        EntryPickModel m = flow.model;
        flow.error = null;
        String key = entryKeys.get(slot);
        if (key != null) {
            if (type.isShiftClick() && !key.startsWith("h")) {
                m.toggleFavourite(key);
                rt.save(flow);
            } else {
                m.choose(key);
            }
            fill();
            return;
        }
        int step = type.isShiftClick() ? 10 : 1;
        switch (slot) {
            case PREV -> m.page(m.page() - 1, EntryPickModel.CHEST_PAGE);
            case NEXT -> m.page(m.page() + 1, EntryPickModel.CHEST_PAGE);
            case TAB -> {
                List<EntryPickModel.Tab> tabs = m.tabs();
                int at = tabs.indexOf(m.tab());
                m.tab(tabs.get(Math.floorMod(at + (type.isRightClick() ? -1 : 1), tabs.size())));
            }
            case SEARCH -> {
                if (type.isRightClick()) m.query("");
                else { search(); return; }
            }
            case LESS -> { if (m.hasAmount()) m.amount(m.amount() - step); else if (m.hasLevel()) m.level(m.level() - step); }
            case MORE -> { if (m.hasAmount()) m.amount(m.amount() + step); else if (m.hasLevel()) m.level(m.level() + step); }
            case EXTRA -> {
                if (m.hasDuration()) {
                    int[] d = EntryPickModel.DURATIONS;
                    int at = 0;
                    for (int i = 0; i < d.length; i++) if (d[i] == m.seconds()) at = i;
                    m.seconds(d[Math.floorMod(at + (type.isRightClick() ? -1 : 1), d.length)]);
                } else if (m.chosen() != null && m.chosen().heldIndex() < 0) {
                    m.toggleFavourite(m.chosen().entry().id());
                    rt.save(flow);
                }
            }
            case CHOSEN -> {
                if (m.chosen() == null) return;
                handOver();
                return;
            }
            case BACK -> {
                rt.end(flow, PickEnd.BACK, false);
                close();
                rt.returnLater(flow, null);
                return;
            }
            default -> { return; }
        }
        fill();
    }

    private void handOver() {
        Player viewer = flow.viewer;
        Result r = rt.finish(flow);
        if (flow.ended) {
            if (rt.flow(viewer) != null || rt.rt.flow(viewer) != null) return;
            close();
            rt.returnLater(flow, r);
            return;
        }
        if (!r.message().isEmpty())
            PlatformCompat.sendMessage(viewer, Component.text("✖ " + PickerRuntime.plain(viewer, r.message()), NamedTextColor.RED));
        fill();
    }

    private void close() {
        switching = true;
        try { if (showing()) flow.viewer.closeInventory(); } finally { switching = false; }
    }

    private void search() {
        Player viewer = flow.viewer;
        close();
        flow.prompting = true;
        Lang lang = PickerRuntime.lang();
        try {
            Vystorm.vystorm_core.main.getApi().dialogs().prompt(rt.core, viewer, lang.ref("pickers.entry.search-title"), lang.ref("pickers.entry.search-question"),
                    flow.model.query(), text -> back(text), () -> back(null), p -> !flow.ended && p.isOnline());
        } catch (RuntimeException | LinkageError failure) {
            DebugMessages.high("[Pickers] Search prompt failed", failure);
            back(null);
        }
    }

    private void back(String text) {
        Vystorm.vystorm_core.schedule.TaskGroup.of(rt.core, "pickers").entity(flow.viewer, () -> {
            flow.prompting = false;
            if (flow.ended || !flow.viewer.isOnline()) return;
            rt.touch(flow);
            if (text != null) flow.model.query(text);
            if (!open()) rt.end(flow, PickEnd.INTERRUPTED, false);
        });
    }

    private void onClose(InventoryCloseEvent event) {
        if (switching || flow.ended || flow.chest != this || event.getInventory() != inventory) return;
        rt.chestClosed(flow, PickerChest.closeReason(event));
    }
}
