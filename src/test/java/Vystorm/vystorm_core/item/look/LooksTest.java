package Vystorm.vystorm_core.item.look;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.pack.AssetRegistry;
import Vystorm.vystorm_core.pack.internal.ContentAssets;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.ColorableArmorMeta;
import org.bukkit.inventory.meta.components.EquippableComponent;
import org.bukkit.inventory.meta.trim.ArmorTrim;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

class LooksTest {
    static final byte[] PNG = {1, 2, 3};
    final AssetRegistry registry = new AssetRegistry();
    final Plugin bloodMoon = plugin("BloodMoon"), other = plugin("OtherPlugin"), core = plugin("vystorm_core");
    final ContentAssets assets = new ContentAssets(registry::register);
    final ArmorTrim trim = mock(ArmorTrim.class);

    static Plugin plugin(String name) { Plugin p = mock(Plugin.class); when(p.getName()).thenReturn(name); return p; }

    static LookSpec helmet() {
        return new LookSpec("bloodmoon:blood_helmet", PNG, PNG, PNG, EquipmentSlot.HEAD, Color.fromRGB(0x8a0303), "minecraft:rib", "minecraft:redstone");
    }

    LookService service(Looks.Mode mode) { return new LookService(assets, () -> mode, spec -> trim); }

    /** Every pack file of every module, as path. */
    Set<String> packPaths() {
        Set<String> paths = new java.util.TreeSet<>();
        registry.modules().forEach(m -> paths.addAll(m.files().keySet()));
        return paths;
    }

    static String text(byte[] bytes) { return new String(bytes, StandardCharsets.UTF_8); }

    @Test void givenHelmetLook_whenPackFilesWritten_thenSixPathsAndEquipmentLayer() {
        Map<String, byte[]> files = LookPackWriter.files(helmet());
        assertEquals(Set.of(
                "assets/bloodmoon/textures/item/blood_helmet.png",
                "assets/bloodmoon/models/item/blood_helmet.json",
                "assets/bloodmoon/items/blood_helmet.json",
                "assets/bloodmoon/textures/entity/equipment/humanoid/blood_helmet.png",
                "assets/bloodmoon/textures/entity/equipment/humanoid_leggings/blood_helmet.png",
                "assets/bloodmoon/equipment/blood_helmet.json"), files.keySet());
        JsonObject equipment = JsonParser.parseString(text(files.get("assets/bloodmoon/equipment/blood_helmet.json"))).getAsJsonObject();
        assertEquals("bloodmoon:blood_helmet", equipment.getAsJsonObject("layers").getAsJsonArray("humanoid").get(0).getAsJsonObject().get("texture").getAsString());
        JsonObject model = JsonParser.parseString(text(files.get("assets/bloodmoon/models/item/blood_helmet.json"))).getAsJsonObject();
        assertEquals("bloodmoon:item/blood_helmet", model.getAsJsonObject("textures").get("layer0").getAsString());
        assertArrayEquals(PNG, files.get("assets/bloodmoon/textures/item/blood_helmet.png"));
    }

    @Test void givenPlainItemLook_whenPackFilesWritten_thenNoArmorFiles() {
        Map<String, byte[]> files = LookPackWriter.files(LookSpec.item("bloodmoon:shard", PNG));
        assertEquals(3, files.size());
    }

    @Test void givenRegisteredLook_whenRegistered_thenModuleInPack() {
        service(Looks.Mode.ITEM_MODEL).register(bloodMoon, helmet());
        assertTrue(registry.hasModule("content-bloodmoon"));
        assertTrue(registry.modules().getFirst().files().containsKey("assets/bloodmoon/equipment/blood_helmet.json"));
    }

    @Test void givenLegacyMode_whenChestplateApplied_thenOnlyDyedTrimmedLeatherAndMarker() {
        LookService looks = service(Looks.Mode.LEGACY);
        LookSpec chest = new LookSpec("bloodmoon:blood_chestplate", PNG, PNG, PNG, EquipmentSlot.CHEST, Color.fromRGB(0x8a0303), "minecraft:rib", "minecraft:redstone");
        looks.register(bloodMoon, chest);
        ItemStack stack = mock(ItemStack.class);
        ColorableArmorMeta meta = mock(ColorableArmorMeta.class);
        PersistentDataContainer pdc = mock(PersistentDataContainer.class);
        when(stack.getItemMeta()).thenReturn(meta);
        when(meta.getPersistentDataContainer()).thenReturn(pdc);
        looks.apply(stack, "bloodmoon:blood_chestplate");
        verify(stack).setType(Material.LEATHER_CHESTPLATE);
        verify(meta).setColor(Color.fromRGB(0x8a0303));
        verify(meta).setTrim(trim);
        verify(meta, never()).setCustomModelData(any());
        verify(pdc).set(eq(Looks.KEY), eq(PersistentDataType.STRING), eq("bloodmoon:blood_chestplate"));
        verify(stack).setItemMeta(meta);
        assertTrue(packPaths().stream().noneMatch(p -> p.startsWith("assets/minecraft/")), "no vanilla overrides: " + packPaths());
    }

    @Test void givenLegacyModeWithoutTrim_whenHelmetApplied_thenDyedLeatherOnly() {
        LookService looks = service(Looks.Mode.LEGACY);
        looks.register(bloodMoon, new LookSpec("bloodmoon:plain_helmet", PNG, PNG, PNG, EquipmentSlot.HEAD, Color.RED, null, null));
        ItemStack stack = mock(ItemStack.class);
        ColorableArmorMeta meta = mock(ColorableArmorMeta.class);
        when(stack.getItemMeta()).thenReturn(meta);
        when(meta.getPersistentDataContainer()).thenReturn(mock(PersistentDataContainer.class));
        looks.apply(stack, "bloodmoon:plain_helmet");
        verify(stack).setType(Material.LEATHER_HELMET);
        verify(meta).setColor(Color.RED);
        verify(meta, never()).setTrim(any());
        verify(meta, never()).setCustomModelData(any());
    }

    @Test void givenEveryModeAndLook_whenRegisteredAndApplied_thenNoFileUnderAssetsMinecraft() {
        for (Looks.Mode mode : Looks.Mode.values()) {
            LookService looks = service(mode);
            looks.register(bloodMoon, helmet());
            looks.register(bloodMoon, LookSpec.item("bloodmoon:shard", PNG));
            for (String key : java.util.List.of("bloodmoon:blood_helmet", "bloodmoon:shard")) {
                ItemStack stack = mock(ItemStack.class);
                when(stack.getType()).thenReturn(Material.IRON_HELMET);
                ColorableArmorMeta meta = mock(ColorableArmorMeta.class);
                when(stack.getItemMeta()).thenReturn(meta);
                when(meta.getPersistentDataContainer()).thenReturn(mock(PersistentDataContainer.class));
                when(meta.getEquippable()).thenReturn(mock(EquippableComponent.class));
                looks.apply(stack, key);
                verify(meta, never()).setCustomModelData(any());
            }
        }
        assertFalse(packPaths().isEmpty());
        assertTrue(packPaths().stream().allMatch(p -> p.startsWith("assets/bloodmoon/")), packPaths().toString());
        assertTrue(registry.modules().stream().allMatch(m -> m.id().equals("content-bloodmoon")), "only the plugin's own module");
    }

    @Test void givenFileOutsideNamespace_whenPut_thenRejected() {
        assertThrows(IllegalArgumentException.class, () -> assets.put(bloodMoon, "bloodmoon", "x",
                Map.of("assets/minecraft/models/item/paper.json", PNG)));
        assertFalse(registry.hasModule("content-bloodmoon"));
    }

    @Test void givenItemModelMode_whenHelmetApplied_thenItemModelAndEquippableAsset() {
        LookService looks = service(Looks.Mode.ITEM_MODEL);
        looks.register(bloodMoon, helmet());
        ItemStack stack = mock(ItemStack.class);
        ItemMeta meta = mock(ItemMeta.class);
        EquippableComponent equippable = mock(EquippableComponent.class);
        when(stack.getItemMeta()).thenReturn(meta);
        when(meta.getEquippable()).thenReturn(equippable);
        when(meta.getPersistentDataContainer()).thenReturn(mock(PersistentDataContainer.class));
        looks.apply(stack, "bloodmoon:blood_helmet");
        NamespacedKey key = new NamespacedKey("bloodmoon", "blood_helmet");
        verify(meta).setItemModel(key);
        verify(equippable).setSlot(EquipmentSlot.HEAD);
        verify(equippable).setModel(key);
        verify(meta).setEquippable(equippable);
        verify(stack, never()).setType(any());
    }

    @Test void givenAppliedItem_whenLookOfAsked_thenPdcValue() {
        LookService looks = service(Looks.Mode.ITEM_MODEL);
        ItemStack stack = mock(ItemStack.class);
        ItemMeta meta = mock(ItemMeta.class);
        PersistentDataContainer pdc = mock(PersistentDataContainer.class);
        when(stack.getItemMeta()).thenReturn(meta);
        when(meta.getPersistentDataContainer()).thenReturn(pdc);
        when(pdc.get(Looks.KEY, PersistentDataType.STRING)).thenReturn("bloodmoon:blood_helmet");
        assertEquals(Optional.of("bloodmoon:blood_helmet"), looks.lookOf(stack));
        assertEquals(Optional.empty(), looks.lookOf(null));
    }

    @Test void givenForeignNamespace_whenRegistered_thenRejected() {
        LookService looks = service(Looks.Mode.ITEM_MODEL);
        assertThrows(IllegalArgumentException.class, () -> looks.register(other, helmet()));
        assertThrows(IllegalArgumentException.class, () -> looks.register(bloodMoon, LookSpec.item("minecraft:stick", PNG)));
        assertFalse(registry.hasModule("content-bloodmoon"));
    }

    @Test void givenUnknownLook_whenApplied_thenRejected() {
        assertThrows(IllegalArgumentException.class, () -> service(Looks.Mode.ITEM_MODEL).apply(mock(ItemStack.class), "bloodmoon:nope"));
    }

    @Test void givenUnregisteredOwner_whenAsked_thenLookGone() {
        LookService looks = service(Looks.Mode.ITEM_MODEL);
        looks.register(bloodMoon, helmet());
        looks.unregisterAll(bloodMoon);
        assertFalse(looks.keys().contains("bloodmoon:blood_helmet"));
    }

    @Test void givenVersions_whenModeChosen_thenByComponentSupport() {
        assertEquals(Looks.Mode.LEGACY, Looks.Mode.forVersion("1.20.6"));
        assertEquals(Looks.Mode.LEGACY, Looks.Mode.forVersion("1.21.1"));
        assertEquals(Looks.Mode.LEGACY, Looks.Mode.forVersion("1.21.2"));
        assertEquals(Looks.Mode.LEGACY, Looks.Mode.forVersion("1.21.3"));
        assertEquals(2, Looks.Mode.values().length, "1.21.2-1.21.3 fold into LEGACY");
        assertEquals(Looks.Mode.ITEM_MODEL, Looks.Mode.forVersion("1.21.4"));
        assertEquals(Looks.Mode.ITEM_MODEL, Looks.Mode.forVersion("26.2"));
        assertEquals(Looks.Mode.ITEM_MODEL, Looks.Mode.forVersion("garbage"));
    }
}
