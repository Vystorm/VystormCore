package Vystorm.vystorm_core.screen.menus;

import Vystorm.vystorm_core.compat.InventoryCompat;
import Vystorm.vystorm_core.screen.MenuBridge;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;

/**
 * The bridge Core asks for every chest menu of a plugin without Core: Core's general one (asked last) or one per chest
 * add-on (only for its target).
 */
final class ScreensBridge implements MenuBridge {
    private final ChestMenus plugin;

    ScreensBridge(ChestMenus plugin) { this.plugin = plugin; }

    static ScreensBridge install(ChestMenus plugin) {
        ScreensBridge bridge = new ScreensBridge(plugin);
        if (plugin.general()) Vystorm.vystorm_core.screen.internal.InventoryScreens.fallbackBridge(plugin.plugin(), bridge);
        else Vystorm.vystorm_core.screen.Screens.bridge(plugin.plugin(), bridge);
        return bridge;
    }

    /** Takes the bridge out of Core again (plugin disabled or reloaded): no old instance stays behind. */
    void uninstall() {
        if (plugin.general()) Vystorm.vystorm_core.screen.internal.InventoryScreens.fallbackBridge(plugin.plugin(), null);
        else Vystorm.vystorm_core.screen.Screens.unbridge(plugin.plugin(), this);
    }

    @Override
    public boolean accepts(Menu menu) {
        String owner = menu.owner().getName();
        if (!plugin.mine(owner)) return false;   // an add-on judges only its own target
        List<String> chain = chain(InventoryCompat.menuHolder(menu.top()));
        String title = plainTitle(menu.view());
        Decision.Slots slots = slots(menu.top());
        Decision decision = Decision.decide(plugin.settings(), owner, chain, title, plugin.learned(), slots, plugin::covered);
        plugin.record(owner, decision);
        if (plugin.settings().logDecisions())
            plugin.plugin().getLogger().info("Menu of " + owner + " (" + (chain.isEmpty() ? "no holder" : chain.get(0)) + ", \"" + title + "\", "
                    + menu.top().getSize() + " slots; " + slots.describe() + "): " + (decision.screen() ? "screen" : "chest") + " [" + decision.reason() + "]");
        return decision.screen();
    }

    /**
     * The chest's title with raw colour codes parsed ({@code format-text}). On Spigot Core only gets the plain chest
     * name (no component titles there): the view's legacy title with its § colours is used instead.
     */
    @Override
    public Component title(Menu menu, Component title) {
        return title(plugin.settings(), title, TextFormat.isFallbackTitle(title) ? legacyTitle(menu.view()) : null);
    }

    static Component title(Settings settings, Component title, String legacyTitle) {
        Component result = title;
        if (TextFormat.isFallbackTitle(title)) {
            Component legacy = TextFormat.legacyTitle(legacyTitle);
            if (legacy != null) result = legacy;
        }
        return settings.formatText() ? TextFormat.format(result) : result;
    }

    /** The view's legacy title (getTitle), or null. Reflection: InventoryView is a class on 1.20.6. */
    private static String legacyTitle(InventoryView view) {
        if (view == null) return null;
        try {
            Object title = InventoryView.class.getMethod("getTitle").invoke(view);
            return title == null ? null : title.toString();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            return null;
        }
    }

    @Override
    public Tile tile(Menu menu, int slot, ItemStack item, Tile tile) {
        tile = details(plugin.settings(), item, tile);
        if (tile == null || tile.hidden()) return tile;
        return hinted(plugin.settings().adapter(menu.owner().getName()), item.getType().name(), tile,
                kind -> plugin.lang().component(menu.player(), kind.langKey));
    }

    /**
     * The add-on's tile hints first (background, its own navigation names), then Core's navigation words. A navigation
     * tile gets Core's label; its own name moves into the lore. Pure apart from {@code label}.
     */
    static Tile hinted(ChestAdapter adapter, String itemType, Tile tile, java.util.function.Function<Navigation, Component> label) {
        String plain = PlainTextComponentSerializer.plainText().serialize(tile.name());
        if (adapter != null && adapter.hides(itemType, plain)) return new Tile(tile.name(), tile.lore(), true);
        Navigation kind = adapter == null ? null : adapter.navigationOf(plain);
        if (kind == null) kind = Navigation.classify(itemType, plain);
        if (kind == null) return tile;
        List<Component> lore = new ArrayList<>();
        lore.add(tile.name());
        lore.addAll(tile.lore());
        return new Tile(label.apply(kind), lore, tile.hidden());
    }

    /**
     * Raw colour codes in name and lore parsed ({@code format-text}) and the chest tooltip's enchantment and effect
     * lines added before the lore ({@code tooltip-details}). Hidden tiles stay as they are.
     */
    static Tile details(Settings settings, ItemStack item, Tile tile) {
        if (tile == null || tile.hidden()) return tile;
        Component name = tile.name();
        List<Component> lore = tile.lore();
        if (settings.formatText()) {
            name = TextFormat.format(name);
            List<Component> formatted = new ArrayList<>(lore.size());
            boolean changed = false;
            for (Component line : lore) {
                Component f = TextFormat.format(line);
                changed |= f != line;
                formatted.add(f);
            }
            if (changed) lore = formatted;
        }
        if (settings.tooltipDetails()) {
            List<Component> extra = TooltipDetails.lines(item);
            if (!extra.isEmpty()) {
                List<Component> joined = new ArrayList<>(extra);
                joined.addAll(lore);
                lore = joined;
            }
        }
        return name == tile.name() && lore == tile.lore() ? tile : new Tile(name, lore, tile.hidden());
    }

    @Override
    public void handedOver(Menu menu, HandOver reason) {
        String owner = menu.owner().getName();
        if (!plugin.mine(owner)) return;
        plugin.handedOver(owner);
        if (reason != HandOver.UNCANCELLED_CLICK || !plugin.settings().learnStorage()) return;
        List<String> chain = chain(InventoryCompat.menuHolder(menu.top()));
        plugin.learn(Decision.storageKey(owner, chain, plainTitle(menu.view())));
    }

    /** The top inventory's contents for the input-window rule; unknown when they cannot be read. */
    static Decision.Slots slots(org.bukkit.inventory.Inventory top) {
        try {
            ItemStack[] items = top.getContents();
            return Decision.Slots.of(items.length,
                    slot -> items[slot] == null || items[slot].getType().isAir() || items[slot].getAmount() <= 0,
                    slot -> items[slot].getType().name().endsWith("GLASS_PANE"),
                    slot -> named(items[slot]));
        } catch (RuntimeException | LinkageError failure) {
            return Decision.Slots.UNKNOWN;
        }
    }

    private static boolean named(ItemStack item) {
        if (!item.hasItemMeta()) return false;
        var meta = item.getItemMeta();
        if (meta == null) return false;
        if (meta.hasDisplayName() || meta.hasLore()) return true;
        try { return meta.hasItemName(); } catch (LinkageError older) { return false; }
    }

    /** The holder's class, its superclasses and interfaces (names), most specific first; empty without a holder. */
    static List<String> chain(Object holder) {
        if (holder == null) return List.of();
        Set<String> names = new LinkedHashSet<>();
        List<Class<?>> todo = new ArrayList<>();
        todo.add(holder.getClass());
        for (int i = 0; i < todo.size(); i++) {
            Class<?> type = todo.get(i);
            if (type == null || type == Object.class || !names.add(type.getName())) continue;
            todo.add(type.getSuperclass());
            todo.addAll(List.of(type.getInterfaces()));
        }
        names.remove("org.bukkit.inventory.InventoryHolder");
        return List.copyOf(names);
    }

    /** The view's title as plain text. Reflection: InventoryView is a class on 1.20.6 and an interface later. */
    static String plainTitle(InventoryView view) {
        if (view == null) return "";
        try {
            Object title = InventoryView.class.getMethod("title").invoke(view);
            if (title instanceof Component component) return PlainTextComponentSerializer.plainText().serialize(component);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) { }
        try {
            Object title = InventoryView.class.getMethod("getTitle").invoke(view);
            return title == null ? "" : title.toString().replaceAll("§.", "");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            return "";
        }
    }
}
