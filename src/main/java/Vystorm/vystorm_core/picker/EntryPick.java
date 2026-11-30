package Vystorm.vystorm_core.picker;

import Vystorm.vystorm_core.compat.registry.RegistryEntry;
import Vystorm.vystorm_core.compat.registry.RegistryKind;
import Vystorm.vystorm_core.panel.Result;
import java.time.Duration;
import java.util.Objects;
import java.util.function.Predicate;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * What Core's item picker and registry picker show (0.74.0, capabilities {@code item-picker} and
 * {@code registry-picker}): one entry of a vanilla registry with a search by English name or id, Recent and Favourites
 * per player, and the value that goes with it: an amount for items, a level and a duration for effects, a level for
 * enchantments (limited to what applies to {@link Builder#forItem(ItemStack) the item}).
 * <pre>{@code
 * return api.gui().pickers().items(action, EntryPick.items("Give item")
 *         .onPick((viewer, picked) -> give(target, picked.item(), picked.amount())).build());
 * return api.gui().pickers().registry(action, EntryPick.of(RegistryKind.EFFECT, "Add effect")
 *         .onPick((viewer, picked) -> addEffect(target, picked.entry(), picked.level(), picked.seconds())).build());
 * }</pre>
 * A choice or Back returns to the calling panel like the player picker ({@link PickReturn}); a timeout, damage,
 * another menu or a quit leave the player where they are and call {@link Builder#onEnd}.
 *
 * @since 0.74.0
 */
public final class EntryPick {
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(180);
    /** Highest effect level the picker offers (the game's own limit is 255). */
    public static final int MAX_EFFECT_LEVEL = 255;
    /** Duration value for "infinite" (effects). */
    public static final int INFINITE = -1;

    @FunctionalInterface
    public interface Handler { Result picked(Player viewer, PickedEntry picked); }

    @FunctionalInterface
    public interface EndHandler { void ended(Player viewer, PickEnd end); }

    private final RegistryKind kind;
    private final Object title;
    private final Object subtitle;
    private final Predicate<RegistryEntry> filter;
    private final ItemStack forItem;
    private final int maxAmount;
    private final int maxLevel;
    private final boolean fromInventory;
    private final Duration timeout;
    private final Handler onPick;
    private final EndHandler onEnd;

    private EntryPick(Builder b) {
        kind = b.kind;
        title = b.title;
        subtitle = b.subtitle;
        filter = b.filter;
        forItem = b.forItem == null ? null : b.forItem.clone();
        maxAmount = b.maxAmount;
        maxLevel = b.maxLevel;
        fromInventory = b.fromInventory;
        timeout = b.timeout;
        onPick = b.onPick;
        onEnd = b.onEnd;
    }

    /** An item picker: every item of the server, amount 1 to 64 by default, the player's hand and inventory as a tab. */
    public static Builder items(Object title) { return new Builder(RegistryKind.ITEM, title); }

    /** A picker for any registry ({@link RegistryKind#EFFECT}, {@link RegistryKind#ENCHANTMENT}, ...). */
    public static Builder of(RegistryKind kind, Object title) { return new Builder(Objects.requireNonNull(kind, "kind"), title); }

    public RegistryKind kind() { return kind; }
    public Object title() { return title; }
    public Object subtitle() { return subtitle; }
    public Predicate<RegistryEntry> filter() { return filter; }
    /** Enchantments: the item they must apply to (a copy), or null for all. */
    public ItemStack forItem() { return forItem == null ? null : forItem.clone(); }
    public int maxAmount() { return maxAmount; }
    /** 0 = the entry's own limit (enchantments) or {@link #MAX_EFFECT_LEVEL} (effects). */
    public int maxLevel() { return maxLevel; }
    public boolean fromInventory() { return fromInventory; }
    public Duration timeout() { return timeout; }
    public Handler onPick() { return onPick; }
    public EndHandler onEnd() { return onEnd; }

    public static final class Builder {
        private final RegistryKind kind;
        private final Object title;
        private Object subtitle;
        private Predicate<RegistryEntry> filter = e -> true;
        private ItemStack forItem;
        private int maxAmount = 64;
        private int maxLevel;
        private boolean fromInventory = true;
        private Duration timeout = DEFAULT_TIMEOUT;
        private Handler onPick;
        private EndHandler onEnd;

        private Builder(RegistryKind kind, Object title) {
            this.kind = kind;
            this.title = Objects.requireNonNull(title, "title");
        }

        public Builder subtitle(Object subtitle) { this.subtitle = subtitle; return this; }

        /** Hides entries (for example items a rank may not give). */
        public Builder filter(Predicate<RegistryEntry> filter) { this.filter = Objects.requireNonNull(filter); return this; }

        /** Enchantments only: offer only those that apply to this item, levels up to each one's normal maximum. */
        public Builder forItem(ItemStack item) { this.forItem = item == null ? null : item.clone(); return this; }

        /** Items: the largest amount (1 to 6400, default 64). */
        public Builder maxAmount(int max) {
            if (max < 1 || max > 6400) throw new IllegalArgumentException("maxAmount needs 1..6400");
            this.maxAmount = max;
            return this;
        }

        /** Effects and enchantments: the highest level offered (1 to 255); 0 = the normal limit. */
        public Builder maxLevel(int max) {
            if (max < 0 || max > MAX_EFFECT_LEVEL) throw new IllegalArgumentException("maxLevel needs 0..255");
            this.maxLevel = max;
            return this;
        }

        /** Items: whether "In my inventory" is offered (copies with name, enchantments and other data; default true). */
        public Builder fromInventory(boolean offer) { this.fromInventory = offer; return this; }

        /** Idle time until the picker closes (10 s to 600 s, default 180 s). */
        public Builder timeout(Duration timeout) {
            Objects.requireNonNull(timeout, "timeout");
            this.timeout = Duration.ofSeconds(Math.max(10, Math.min(600, timeout.toSeconds())));
            return this;
        }

        public Builder onPick(Handler handler) { this.onPick = Objects.requireNonNull(handler); return this; }

        public Builder onEnd(EndHandler handler) { this.onEnd = handler; return this; }

        public EntryPick build() {
            if (onPick == null) throw new IllegalStateException("EntryPick needs onPick(...)");
            return new EntryPick(this);
        }
    }
}
