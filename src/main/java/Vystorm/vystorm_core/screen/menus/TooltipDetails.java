package Vystorm.vystorm_core.screen.menus;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionEffect;

/**
 * The lines a chest tooltip shows besides name and lore: enchantments, the stored enchantments of a book and the
 * effects of a potion or tipped arrow. A screen tile only has name and lore, so without these an auction or shop
 * menu hides what an item really is. Each part honours the item's own hide flags (HIDE_ENCHANTS, HIDE_STORED_ENCHANTS,
 * HIDE_ADDITIONAL_TOOLTIP / HIDE_POTION_EFFECTS, a hidden tooltip), so a menu that hides them in the chest hides them
 * on the screen too. Each part is one line (the screen's hint line shows three lore lines), in the order of the
 * vanilla tooltip: before the lore. Bukkit types that changed between class and interface (Enchantment,
 * PotionEffectType, PotionType) are only used through {@link Keyed} or reflection, so this runs on 1.20.6 to 26.x.
 */
final class TooltipDetails {
    private TooltipDetails() {}

    /** A named part of a tooltip: translation key and level or strength (0 = none shown). */
    record Entry(String translationKey, int level, boolean curse, String duration) {}

    /** The extra lines for {@code item}; empty when there is nothing to add or the item hides it. */
    static List<Component> lines(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return List.of();
        ItemMeta meta;
        try { meta = item.getItemMeta(); } catch (RuntimeException | LinkageError failure) { return List.of(); }
        if (meta == null || hiddenTooltip(meta)) return List.of();
        Set<String> flags = flagNames(meta);
        List<Component> out = new ArrayList<>();
        if (meta instanceof PotionMeta potion && !flags.contains("HIDE_POTION_EFFECTS") && !flags.contains("HIDE_ADDITIONAL_TOOLTIP"))
            add(out, effectLine(effects(potion)));
        if (meta instanceof EnchantmentStorageMeta book && !flags.contains("HIDE_STORED_ENCHANTS") && !flags.contains("HIDE_ADDITIONAL_TOOLTIP"))
            add(out, enchantLine(enchants(book.getStoredEnchants(), TooltipDetails::maxLevel)));
        if (!flags.contains("HIDE_ENCHANTS")) add(out, enchantLine(enchants(meta.getEnchants(), TooltipDetails::maxLevel)));
        return out;
    }

    private static void add(List<Component> out, Component line) { if (line != null) out.add(line); }

    /** One gray line "Sharpness V, Unbreaking III"; curses red. Null when empty. */
    static Component enchantLine(List<Entry> entries) {
        if (entries.isEmpty()) return null;
        List<Component> parts = new ArrayList<>();
        for (Entry e : entries) {
            Component part = Component.translatable(e.translationKey());
            if (e.level() > 0) part = part.append(Component.space()).append(level(e.level()));
            parts.add(part.color(e.curse() ? NamedTextColor.RED : NamedTextColor.GRAY));
        }
        return Component.join(JoinConfiguration.separator(Component.text(", ", NamedTextColor.GRAY)), parts).decoration(TextDecoration.ITALIC, false);
    }

    /** One blue line "Speed II (3:00), Regeneration (0:45)". Null when empty. */
    static Component effectLine(List<Entry> entries) {
        if (entries.isEmpty()) return null;
        List<Component> parts = new ArrayList<>();
        for (Entry e : entries) {
            Component part = Component.translatable(e.translationKey());
            if (e.level() > 1) part = part.append(Component.space()).append(potency(e.level()));
            if (e.duration() != null) part = part.append(Component.text(" (" + e.duration() + ")"));
            parts.add(part.color(NamedTextColor.BLUE));
        }
        return Component.join(JoinConfiguration.separator(Component.text(", ", NamedTextColor.BLUE)), parts).decoration(TextDecoration.ITALIC, false);
    }

    static Component level(int level) {
        return level >= 1 && level <= 10 ? Component.translatable("enchantment.level." + level) : Component.text(level);
    }

    static Component potency(int level) {
        return level >= 2 && level <= 6 ? Component.translatable("potion.potency." + (level - 1)) : Component.text(level);
    }

    /** "m:ss" for ticks; null for instant effects (1 tick) and endless ones (-1). */
    static String duration(int ticks) {
        if (ticks <= 1) return null;
        int seconds = ticks / 20;
        return seconds / 60 + ":" + String.format(Locale.ROOT, "%02d", seconds % 60);
    }

    /** {@code maxLevel}: the enchantment's highest level, 0 when unknown (then the level is always shown). */
    static List<Entry> enchants(Map<?, Integer> enchants, java.util.function.ToIntFunction<Object> maxLevel) {
        if (enchants == null || enchants.isEmpty()) return List.of();
        List<Entry> out = new ArrayList<>();
        for (Map.Entry<?, Integer> e : enchants.entrySet()) {
            NamespacedKey key = key(e.getKey());
            if (key == null) continue;
            int level = e.getValue() == null ? 1 : e.getValue();
            boolean showLevel = level != 1 || maxLevel.applyAsInt(e.getKey()) != 1;
            out.add(new Entry("enchantment." + key.getNamespace() + "." + key.getKey(), showLevel ? level : 0,
                    key.getKey().contains("curse"), null));
        }
        return out;
    }

    static List<Entry> effects(PotionMeta potion) {
        List<PotionEffect> all = new ArrayList<>(baseEffects(potion));
        try { all.addAll(potion.getCustomEffects()); } catch (RuntimeException | LinkageError ignored) { }
        List<Entry> out = new ArrayList<>();
        for (PotionEffect effect : all) {
            NamespacedKey key = key(effect.getType());
            if (key == null) continue;
            out.add(new Entry("effect." + key.getNamespace() + "." + key.getKey(), effect.getAmplifier() + 1, false, duration(effect.getDuration())));
        }
        return out;
    }

    /** The effects of the base potion type (1.20.2+), read by reflection: PotionType is an enum on older servers. */
    @SuppressWarnings("unchecked")
    private static Collection<PotionEffect> baseEffects(PotionMeta potion) {
        try {
            var getter = PotionMeta.class.getMethod("getBasePotionType");
            Object type = getter.invoke(potion);
            if (type == null) return List.of();
            Object effects = getter.getReturnType().getMethod("getPotionEffects").invoke(type);
            return effects instanceof Collection<?> c ? (Collection<PotionEffect>) c : List.of();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return List.of();
        }
    }

    private static NamespacedKey key(Object keyed) {
        if (!(keyed instanceof Keyed k)) return null;
        try { return k.getKey(); } catch (RuntimeException | LinkageError failure) { return null; }
    }

    /** Enchantment is a class on 1.20.6 and an interface later: ask by reflection. 0 when unknown. */
    private static int maxLevel(Object enchantment) {
        if (!(enchantment instanceof Enchantment)) return 0;
        try {
            Object max = Enchantment.class.getMethod("getMaxLevel").invoke(enchantment);
            return max instanceof Integer i ? i : 0;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unknown) {
            return 0;
        }
    }

    private static Set<String> flagNames(ItemMeta meta) {
        Set<String> names = new HashSet<>();
        try { for (ItemFlag flag : meta.getItemFlags()) names.add(flag.name()); } catch (RuntimeException | LinkageError ignored) { }
        return names;
    }

    /** A hidden tooltip (1.20.5+) shows nothing in the chest. */
    private static boolean hiddenTooltip(ItemMeta meta) {
        try {
            Object hidden = ItemMeta.class.getMethod("isHideTooltip").invoke(meta);
            return Boolean.TRUE.equals(hidden);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError older) {
            return false;
        }
    }
}
