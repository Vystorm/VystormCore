package Vystorm.vystorm_core.item.look;

import java.util.Objects;
import java.util.regex.Pattern;
import org.bukkit.Color;
import org.bukkit.inventory.EquipmentSlot;

/**
 * An own look for an item ({@code api.items().looks()}): the item texture and, for armor, the two worn layer
 * textures and the slot. On Minecraft 1.20.6 to 1.21.1 worn textures cannot change: armor then shows as leather
 * armor dyed with {@code fallbackDye}, with an armor trim from {@code fallbackTrimPattern} and
 * {@code fallbackTrimMaterial} (vanilla keys such as {@code minecraft:rib} and {@code minecraft:redstone}) if set.
 *
 * @param key                  {@code namespace:id}; the namespace is the registering plugin's name in lower case
 * @param itemTexturePng       16x16 item texture (PNG bytes), required
 * @param armorLayer1Png       64x32 worn texture for helmet, chestplate and boots (layer 1); null for plain items
 * @param armorLayer2Png       64x32 worn texture for leggings (layer 2); may be null
 * @param slot                 HEAD, CHEST, LEGS or FEET for armor; null for plain items
 * @param fallbackDye          leather colour on old servers; may be null
 * @param fallbackTrimPattern  trim pattern key on old servers; may be null
 * @param fallbackTrimMaterial trim material key on old servers; may be null
 * @since 0.75.0
 */
public record LookSpec(String key, byte[] itemTexturePng, byte[] armorLayer1Png, byte[] armorLayer2Png, EquipmentSlot slot,
                       Color fallbackDye, String fallbackTrimPattern, String fallbackTrimMaterial) {
    private static final Pattern KEY = Pattern.compile("[a-z0-9_.-]{1,64}:[a-z0-9_./-]{1,128}");

    public LookSpec {
        Objects.requireNonNull(key, "key");
        if (!KEY.matcher(key).matches() || key.contains("..")) throw new IllegalArgumentException("look key must be namespace:id in lower case: " + key);
        Objects.requireNonNull(itemTexturePng, "itemTexturePng");
        if (slot != null && !armorSlot(slot)) throw new IllegalArgumentException("armor slot must be HEAD, CHEST, LEGS or FEET: " + slot);
    }

    /** A plain item look without armor parts. */
    public static LookSpec item(String key, byte[] itemTexturePng) { return new LookSpec(key, itemTexturePng, null, null, null, null, null, null); }

    /** An armor look. */
    public static LookSpec armor(String key, byte[] itemTexturePng, byte[] layer1Png, byte[] layer2Png, EquipmentSlot slot, Color fallbackDye) {
        return new LookSpec(key, itemTexturePng, layer1Png, layer2Png, Objects.requireNonNull(slot, "slot"), fallbackDye, null, null);
    }

    /** The part before the colon. */
    public String namespace() { return key.substring(0, key.indexOf(':')); }

    /** The part after the colon. */
    public String id() { return key.substring(key.indexOf(':') + 1); }

    /** True when the look has a slot and at least one worn layer. */
    public boolean armor() { return slot != null && (armorLayer1Png != null || armorLayer2Png != null); }

    static boolean armorSlot(EquipmentSlot slot) {
        return slot == EquipmentSlot.HEAD || slot == EquipmentSlot.CHEST || slot == EquipmentSlot.LEGS || slot == EquipmentSlot.FEET;
    }
}
