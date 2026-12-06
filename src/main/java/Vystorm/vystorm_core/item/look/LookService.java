package Vystorm.vystorm_core.item.look;

import Vystorm.vystorm_core.pack.internal.ContentAssets;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ArmorMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.inventory.meta.trim.ArmorTrim;
import org.bukkit.inventory.meta.trim.TrimMaterial;
import org.bukkit.inventory.meta.trim.TrimPattern;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/** The look registry behind {@link Looks}; constructed directly in tests. */
final class LookService {
    private record Registered(Plugin owner, LookSpec spec) {}

    private final ContentAssets assets;
    private final Supplier<Looks.Mode> mode;
    private final Map<String, Registered> looks = new ConcurrentHashMap<>();

    private final Function<LookSpec, ArmorTrim> trims;

    LookService(ContentAssets assets, Supplier<Looks.Mode> mode) { this(assets, mode, LookService::registryTrim); }

    /** {@code trims}: the fallback trim of a spec (tests replace the registry lookup). */
    LookService(ContentAssets assets, Supplier<Looks.Mode> mode, Function<LookSpec, ArmorTrim> trims) {
        this.assets = assets;
        this.mode = mode;
        this.trims = trims;
    }

    void register(Plugin owner, LookSpec spec) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(spec, "spec");
        ContentAssets.checkNamespace(owner, spec.namespace());
        // only files under the plugin's own namespace; never a vanilla override, on any server
        assets.put(owner, spec.namespace(), "look/" + spec.id(), LookPackWriter.files(spec));
        looks.put(spec.key(), new Registered(owner, spec));
    }

    ItemStack apply(ItemStack item, String key) {
        Registered look = key == null ? null : looks.get(key.toLowerCase(Locale.ROOT));
        if (look == null) throw new IllegalArgumentException("Unknown look: " + key + " (register it first with api.items().looks().register)");
        if (item == null) return null;
        LookSpec spec = look.spec();
        Looks.Mode current = mode.get();
        if (current == Looks.Mode.LEGACY && spec.slot() != null) item.setType(leather(spec.slot()));
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;
        NamespacedKey asset = new NamespacedKey(spec.namespace(), spec.id());
        switch (current) {
            case ITEM_MODEL -> {
                setItemModel(meta, asset);
                equip(meta, spec, asset);
            }
            case LEGACY -> {
                // the fallback look only: no custom_model_data, Core's pack is not for these clients
                if (meta instanceof LeatherArmorMeta leather && spec.fallbackDye() != null) leather.setColor(spec.fallbackDye());
                trim(meta, spec, trims);
            }
        }
        meta.getPersistentDataContainer().set(Looks.KEY, PersistentDataType.STRING, spec.key());
        item.setItemMeta(meta);
        return item;
    }

    Optional<String> lookOf(ItemStack item) {
        if (item == null) return Optional.empty();
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return Optional.empty();
        return Optional.ofNullable(meta.getPersistentDataContainer().get(Looks.KEY, PersistentDataType.STRING));
    }

    Optional<LookSpec> get(String key) {
        Registered look = key == null ? null : looks.get(key.toLowerCase(Locale.ROOT));
        return look == null ? Optional.empty() : Optional.of(look.spec());
    }

    Set<String> keys() { return Set.copyOf(looks.keySet()); }

    void unregisterAll(Plugin owner) {
        looks.values().removeIf(look -> look.owner() == owner);
        assets.release(owner);
    }

    /** {@code item_model} (1.21.4+), reached by reflection: main compiles against the 1.20.6 API. */
    static boolean setItemModel(ItemMeta meta, NamespacedKey asset) {
        try {
            ItemMeta.class.getMethod("setItemModel", NamespacedKey.class).invoke(meta, asset);
            return true;
        } catch (ReflectiveOperationException | LinkageError unsupported) {
            return false;
        }
    }

    /** The {@code equippable} component (1.21.2+) with slot and asset, by reflection. */
    static boolean equip(ItemMeta meta, EquipmentSlot slot, NamespacedKey asset) {
        try {
            Class<?> type = Class.forName("org.bukkit.inventory.meta.components.EquippableComponent");
            Object equippable = ItemMeta.class.getMethod("getEquippable").invoke(meta);
            type.getMethod("setSlot", EquipmentSlot.class).invoke(equippable, slot);
            type.getMethod("setModel", NamespacedKey.class).invoke(equippable, asset);
            ItemMeta.class.getMethod("setEquippable", type).invoke(meta, equippable);
            return true;
        } catch (ReflectiveOperationException | LinkageError unsupported) {
            // a server without the equippable component keeps the item's own worn look
            return false;
        }
    }

    private static void equip(ItemMeta meta, LookSpec spec, NamespacedKey asset) {
        if (spec.armor()) equip(meta, spec.slot(), asset);
    }

    private static void trim(ItemMeta meta, LookSpec spec, Function<LookSpec, ArmorTrim> trims) {
        if (!(meta instanceof ArmorMeta armor) || spec.fallbackTrimPattern() == null || spec.fallbackTrimMaterial() == null) return;
        try {
            ArmorTrim trim = trims.apply(spec);
            if (trim != null) armor.setTrim(trim);
        } catch (RuntimeException | LinkageError unsupported) {
            // no trim: the dyed leather alone is the fallback look
        }
    }

    /** The spec's fallback trim from the server registries, or null when one of them is unknown. */
    static ArmorTrim registryTrim(LookSpec spec) {
        TrimPattern pattern = Registry.TRIM_PATTERN.get(Objects.requireNonNull(NamespacedKey.fromString(spec.fallbackTrimPattern())));
        TrimMaterial material = Registry.TRIM_MATERIAL.get(Objects.requireNonNull(NamespacedKey.fromString(spec.fallbackTrimMaterial())));
        return pattern != null && material != null ? new ArmorTrim(material, pattern) : null;
    }

    static Material leather(EquipmentSlot slot) {
        return switch (slot) {
            case HEAD -> Material.LEATHER_HELMET;
            case CHEST -> Material.LEATHER_CHESTPLATE;
            case LEGS -> Material.LEATHER_LEGGINGS;
            case FEET -> Material.LEATHER_BOOTS;
            default -> throw new IllegalArgumentException("not an armor slot: " + slot);
        };
    }
}
