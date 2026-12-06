package Vystorm.vystorm_core.item.look;

import Vystorm.vystorm_core.compat.PlatformCompat;
import Vystorm.vystorm_core.pack.internal.ContentAssets;
import java.util.Optional;
import java.util.Set;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/**
 * Own item and armor looks ({@code api.items().looks()}). A plugin registers a {@link LookSpec} once (Core writes the
 * textures, the item model and, for armor, the worn textures into its resource pack under the plugin's namespace) and
 * applies the look to item stacks. It works for players and mobs alike: a mob wearing the item shows the same look.
 *
 * <pre>{@code
 * core.items().looks().register(this, LookSpec.armor("bloodmoon:blood_helmet", itemPng, layer1, layer2, EquipmentSlot.HEAD, Color.MAROON));
 * ItemStack helmet = core.items().looks().apply(new ItemStack(Material.IRON_HELMET), "bloodmoon:blood_helmet");
 * }</pre>
 *
 * <p>What {@link #apply} sets depends on the server ({@link Mode}): 1.21.4 and newer the {@code item_model} and the
 * {@code equippable} asset; before 1.21.4 only the fallback look of the {@link LookSpec}: armor becomes leather dyed
 * with {@code fallbackDye} and an optional trim, other items keep their vanilla look. Core writes no vanilla model
 * overrides and no custom_model_data (its pack targets 1.21.4+ clients only). Every applied item carries the look key
 * in its data ({@link #KEY}), so renamed items still know their look.
 *
 * <p>Thread rules: {@code register} on any thread; {@code apply} like any item change.
 *
 * @since 0.75.0
 */
public final class Looks {
    /** Data key {@code vystorm_core:look} with the look key on every applied item. */
    public static final NamespacedKey KEY = new NamespacedKey("vystorm_core", "look");

    /** Which item parts carry the look on this server. */
    public enum Mode {
        /** Minecraft 1.21.4+: {@code item_model} and the equippable asset. */
        ITEM_MODEL,
        /** Before Minecraft 1.21.4: the fallback look only (armor as dyed leather with a trim), nothing from the pack. */
        LEGACY;

        /** The mode for a Minecraft version such as {@code 1.20.6} or {@code 26.2}; unknown text counts as new. */
        public static Mode forVersion(String version) {
            int[] v = parse(version);
            if (v == null || v[0] != 1) return ITEM_MODEL;
            if (v[1] > 21) return ITEM_MODEL;
            if (v[1] < 21) return LEGACY;
            return v[2] >= 4 ? ITEM_MODEL : LEGACY;
        }

        private static int[] parse(String version) {
            if (version == null) return null;
            String[] parts = version.trim().split("[.\\-]");
            int[] out = new int[3];
            try {
                for (int i = 0; i < 3; i++) out[i] = i < parts.length ? Integer.parseInt(parts[i]) : 0;
            } catch (NumberFormatException notAVersion) {
                if (out[0] == 0) return null;
            }
            return out;
        }
    }

    private static volatile LookService service;

    private Looks() {}

    static LookService service() {
        LookService current = service;
        if (current != null) return current;
        synchronized (Looks.class) {
            if (service == null) {
                Mode mode = Mode.forVersion(PlatformCompat.getMinecraftVersion());
                service = new LookService(ContentAssets.shared(), () -> mode);
            }
            return service;
        }
    }

    /**
     * Registers or replaces a look and writes its files into Core's pack. The key's namespace must be the owner's name
     * in lower case (BloodMoon: {@code bloodmoon:...}), else {@link IllegalArgumentException}.
     */
    public static void register(Plugin owner, LookSpec spec) { service().register(owner, spec); }

    /**
     * Gives the item the registered look and returns it (the same stack; before 1.21.4 an armor piece becomes dyed
     * leather). Unknown key: {@link IllegalArgumentException}. A null item returns null.
     */
    public static ItemStack apply(ItemStack item, String key) { return service().apply(item, key); }

    /** The look key of an item, from its data. */
    public static Optional<String> lookOf(ItemStack item) { return service().lookOf(item); }

    /** The registered spec of a look. */
    public static Optional<LookSpec> get(String key) { return service().get(key); }

    /** All registered look keys. */
    public static Set<String> keys() { return service().keys(); }

    /** The mode of this server. */
    public static Mode mode() { return Mode.forVersion(PlatformCompat.getMinecraftVersion()); }

    /** Removes the looks of a plugin (Core does this when the plugin is disabled). */
    public static void unregisterAll(Plugin owner) {
        LookService current = service;
        if (current != null) current.unregisterAll(owner);
    }
}
