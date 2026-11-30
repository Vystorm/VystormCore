package Vystorm.vystorm_core.picker.internal;

import Vystorm.vystorm_core.compat.registry.RegistryEntry;
import Vystorm.vystorm_core.compat.registry.RegistryKind;
import Vystorm.vystorm_core.compat.registry.internal.RegistryCatalog;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * State of one item or registry pick (0.74.0), without server access: the entries the pick allows, the tab
 * (category, Recent, Favourites, inventory), the search, the page, the chosen entry and its value (amount, level,
 * duration). The screen and Core's chest show the same model. Core-internal.
 */
public final class EntryPickModel {
    /** Grid page on screens (6 rows of 9), the chest's 45 slots, and 5 list rows (they fit beside the card without scrolling). */
    static final int SCREEN_PAGE = 54, CHEST_PAGE = 45, LIST_PAGE = 5;
    /** Recent and Favourites per player. */
    static final int MAX_RECENT = 18, MAX_FAVOURITES = 45;
    /** Duration presets of effects in seconds ({@link Vystorm.vystorm_core.picker.EntryPick#INFINITE} last). */
    static final int[] DURATIONS = {10, 30, 60, 300, 1800, -1};

    /** Tabs; categories only for items. */
    public enum Tab { ALL, BLOCKS, TOOLS, FOOD, OTHER, RECENT, FAVOURITES, INVENTORY }

    /** An entry as shown: the registry entry and, for the inventory tab, the exact stack (index into {@link #held}). */
    public record Choice(RegistryEntry entry, int heldIndex) {
        public String key() { return heldIndex >= 0 ? "h" + heldIndex : entry.id(); }
    }

    private final RegistryKind kind;
    private final List<RegistryEntry> all;
    private final Function<String, Tab> category;
    private final List<RegistryEntry> held;
    private final int maxAmount, maxLevel;
    private final List<String> recent;
    private final List<String> favourites;
    private Tab tab;
    private String query = "";
    private int page;
    private Choice chosen;
    private int amount = 1, level = 1, seconds = 30;

    /**
     * @param all       entries the pick allows (filter and applicability done), any order
     * @param category  items: the category of an item id; others: ignored
     * @param held      items in the player's inventory (registry entry per stack), for the inventory tab
     * @param maxLevel  highest level for effects (enchantments use each entry's own maximum when this is 0)
     */
    public EntryPickModel(RegistryKind kind, List<RegistryEntry> all, Function<String, Tab> category, List<RegistryEntry> held,
                          int maxAmount, int maxLevel, List<String> recent, List<String> favourites) {
        this.kind = Objects.requireNonNull(kind);
        this.all = List.copyOf(all);
        this.category = category == null ? id -> Tab.OTHER : category;
        this.held = held == null ? List.of() : List.copyOf(held);
        this.maxAmount = Math.max(1, maxAmount);
        this.maxLevel = maxLevel;
        this.recent = new ArrayList<>(recent == null ? List.of() : recent);
        this.favourites = new ArrayList<>(favourites == null ? List.of() : favourites);
        this.tab = Tab.ALL;
    }

    public RegistryKind kind() { return kind; }
    public Tab tab() { return tab; }
    public String query() { return query; }
    public int page() { return page; }
    public Choice chosen() { return chosen; }
    public int amount() { return amount; }
    public int level() { return level; }
    public int seconds() { return seconds; }
    public List<String> recent() { return List.copyOf(recent); }
    public List<String> favourites() { return List.copyOf(favourites); }
    public List<RegistryEntry> held() { return held; }
    public int total() { return all.size(); }

    /** The tabs of this kind, in order. */
    public List<Tab> tabs() {
        if (kind == RegistryKind.ITEM) {
            List<Tab> out = new ArrayList<>(List.of(Tab.ALL, Tab.BLOCKS, Tab.TOOLS, Tab.FOOD, Tab.OTHER, Tab.RECENT, Tab.FAVOURITES));
            if (!held.isEmpty()) out.add(Tab.INVENTORY);
            return out;
        }
        return List.of(Tab.ALL, Tab.RECENT, Tab.FAVOURITES);
    }

    public void tab(Tab tab) {
        if (tabs().contains(tab)) { this.tab = tab; this.page = 0; }
    }

    /** A new search goes to the whole list (the tab "All"). */
    public void query(String q) {
        this.query = q == null ? "" : q.strip();
        if (!this.query.isEmpty() && tab != Tab.INVENTORY) this.tab = Tab.ALL;
        this.page = 0;
    }

    /** What the tab and the search show. */
    public List<Choice> shown() {
        List<Choice> out = new ArrayList<>();
        switch (tab) {
            case INVENTORY -> {
                for (int i = 0; i < held.size(); i++) out.add(new Choice(held.get(i), i));
                if (!query.isEmpty()) {
                    Set<String> hits = ids(RegistryCatalog.search(held, query, 0));
                    out.removeIf(c -> !hits.contains(c.entry().id()));
                }
                return out;
            }
            case RECENT, FAVOURITES -> {
                Map<String, RegistryEntry> byId = new LinkedHashMap<>();
                for (RegistryEntry e : all) byId.put(e.id(), e);
                for (String id : tab == Tab.RECENT ? recent : favourites) {
                    RegistryEntry e = byId.get(id);
                    if (e != null) out.add(new Choice(e, -1));
                }
                if (!query.isEmpty()) {
                    Set<String> hits = ids(RegistryCatalog.search(out.stream().map(Choice::entry).toList(), query, 0));
                    out.removeIf(c -> !hits.contains(c.entry().id()));
                }
                return out;
            }
            default -> {
                List<RegistryEntry> base = tab == Tab.ALL ? all : all.stream().filter(e -> category.apply(e.id()) == tab).toList();
                for (RegistryEntry e : RegistryCatalog.search(base, query, 0)) out.add(new Choice(e, -1));
                return out;
            }
        }
    }

    private static Set<String> ids(List<RegistryEntry> list) {
        return list.stream().map(RegistryEntry::id).collect(java.util.stream.Collectors.toSet());
    }

    public int pages(int perPage) { return Math.max(1, (shown().size() + perPage - 1) / perPage); }

    public void page(int page, int perPage) { this.page = Math.max(0, Math.min(pages(perPage) - 1, page)); }

    public List<Choice> pageOf(int perPage) {
        List<Choice> s = shown();
        int from = Math.min(s.size(), page * perPage);
        return s.subList(from, Math.min(s.size(), from + perPage));
    }

    /** Chooses a shown entry by key; false when it is not shown. Levels and amounts are kept inside the new limits. */
    public boolean choose(String key) {
        for (Choice c : shown()) {
            if (!c.key().equals(key)) continue;
            chosen = c;
            amount(amount);
            level(level);
            return true;
        }
        return false;
    }

    public void amount(int v) { amount = Math.max(1, Math.min(maxAmount, v)); }

    public int maxAmount() { return maxAmount; }

    /** Highest level of the chosen entry: the pick's limit, else the enchantment's own, else 255 for effects. */
    public int maxLevel() {
        if (kind == RegistryKind.ENCHANTMENT) {
            int own = chosen == null ? 1 : Math.max(1, chosen.entry().maxLevel());
            return maxLevel > 0 ? Math.min(maxLevel, Math.max(own, 1)) : own;
        }
        return maxLevel > 0 ? maxLevel : 255;
    }

    public void level(int v) { level = Math.max(1, Math.min(maxLevel(), v)); }

    public void seconds(int v) { seconds = v == -1 ? -1 : Math.max(1, Math.min(1_000_000, v)); }

    /** Whether the value rows apply: amount for items, level for effects and enchantments, duration for effects. */
    public boolean hasAmount() { return kind == RegistryKind.ITEM; }
    public boolean hasLevel() { return kind == RegistryKind.EFFECT || kind == RegistryKind.ENCHANTMENT; }
    public boolean hasDuration() { return kind == RegistryKind.EFFECT; }

    /**
     * Whether the amount or level can really be changed: a range of one value (amount 1..1, Mending's level I) is no
     * field, the panel schema refuses min == max (0.74.0 fix).
     */
    public boolean amountField() { return hasAmount() && maxAmount > 1; }
    public boolean levelField() { return hasLevel() && maxLevel() > 1; }

    /**
     * Whether the pick has a value to set before it finishes: false for an item pick with {@code maxAmount(1)} and for
     * registries without level or duration. Such a pick finishes with the click on an entry.
     */
    public boolean needsValue() {
        return switch (kind) {
            case ITEM -> maxAmount > 1;
            case EFFECT -> true;
            case ENCHANTMENT -> maxLevel != 1;
            default -> false;
        };
    }

    public boolean favourite(String id) { return favourites.contains(id); }

    /** Stars or unstars an entry; the newest first, at most {@link #MAX_FAVOURITES}. */
    public void toggleFavourite(String id) {
        if (!favourites.remove(id)) {
            favourites.addFirst(id);
            while (favourites.size() > MAX_FAVOURITES) favourites.removeLast();
        }
    }

    /** After a choice: the entry moves to the front of Recent. */
    public void used(String id) {
        recent.remove(id);
        recent.addFirst(id);
        while (recent.size() > MAX_RECENT) recent.removeLast();
    }
}
