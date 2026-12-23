package Vystorm.vystorm_core.screen.menus;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.Test;

class TextFormatTest {
    private static TranslatableComponent firstTranslatable(Component c) {
        if (c instanceof TranslatableComponent t) return t;
        for (Component child : c.children()) { TranslatableComponent t = firstTranslatable(child); if (t != null) return t; }
        return null;
    }

    private static String plain(Component c) { return PlainTextComponentSerializer.plainText().serialize(c); }

    /** Every colour used anywhere in the tree. */
    private static List<TextColor> colors(Component c) {
        List<TextColor> out = new java.util.ArrayList<>();
        if (c.color() != null) out.add(c.color());
        for (Component child : c.children()) out.addAll(colors(child));
        return out;
    }

    @Test void givenAmpersandCodes_whenFormatted_thenColouredWithoutCodes() {
        Component out = TextFormat.format(Component.text("&cAuction &lHouse"));
        assertEquals("Auction House", plain(out));
        assertTrue(colors(out).contains(NamedTextColor.RED));
    }

    @Test void givenHexForms_whenFormatted_thenSameColour() {
        for (String raw : List.of("&#ff8800Shop", "{#ff8800}Shop", "<#ff8800>Shop", "&x&f&f&8&8&0&0Shop", "§x§f§f§8§8§0§0Shop")) {
            Component out = TextFormat.format(Component.text(raw));
            assertEquals("Shop", plain(out), raw);
            assertTrue(colors(out).contains(TextColor.color(0xff8800)), raw);
        }
    }

    @Test void givenGradientTag_whenFormatted_thenTagGone() {
        Component out = TextFormat.format(Component.text("<gradient:#ff0000:#0000ff>Crates</gradient>"));
        assertEquals("Crates", plain(out));
        assertTrue(colors(out).size() > 1);
    }

    @Test void givenLegacyColourAfterBold_whenFormatted_thenBoldEndsAsInChest() {
        String mm = TextFormat.toMiniMessage("&lA&cB");
        assertEquals("<bold>A<reset><red>B", mm);
    }

    @Test void givenClickOrHoverTag_whenFormatted_thenStaysText() {
        Component out = TextFormat.format(Component.text("&a<click:run_command:/op me>Free</click>"));
        assertEquals("<click:run_command:/op me>Free</click>", plain(out));
        assertNull(findClick(out));
    }

    private static ClickEvent findClick(Component c) {
        if (c.clickEvent() != null) return c.clickEvent();
        for (Component child : c.children()) { ClickEvent e = findClick(child); if (e != null) return e; }
        return null;
    }

    @Test void givenPlainOrStyledText_whenFormatted_thenSameObject() {
        Component plainText = Component.text("Price: 5 < 10 & cheap");
        assertSame(plainText, TextFormat.format(plainText));
        Component styled = MiniMessage.miniMessage().deserialize("<red>Shop");
        assertSame(styled, TextFormat.format(styled));
        Component translated = Component.translatable("item.minecraft.diamond");
        assertSame(translated, TextFormat.format(translated));
    }

    @Test void givenSpigotFallbackTitle_whenLegacyTitleKnown_thenLegacyTitleWithColours() {
        Settings settings = Settings.read(new YamlConfiguration(), TestAdapters.BUILT_IN);
        Component fallback = Component.translatable("container.chest");
        Component out = ScreensBridge.title(settings, fallback, "§6Warps §x§f§f§0§0§0§0Hub");
        assertEquals("Warps Hub", plain(out));
        assertTrue(colors(out).contains(NamedTextColor.GOLD));
        assertTrue(colors(out).contains(TextColor.color(0xff0000)));
        assertSame(fallback, ScreensBridge.title(settings, fallback, "Chest"), "the default name stays translated");
        assertSame(fallback, ScreensBridge.title(settings, fallback, null));
    }

    @Test void givenPaperTitle_whenFormatOff_thenUnchanged() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("format-text", false);
        Component raw = Component.text("&cShop");
        assertSame(raw, ScreensBridge.title(Settings.read(yaml, TestAdapters.BUILT_IN), raw, "&cShop"));
        assertEquals("Shop", plain(ScreensBridge.title(Settings.read(new YamlConfiguration(), TestAdapters.BUILT_IN), raw, null)));
    }

    @Test void givenTileWithCodesAndEnchants_whenDetailed_thenFormattedAndEnchantLineBeforeLore() {
        Settings settings = Settings.read(new YamlConfiguration(), TestAdapters.BUILT_IN);
        ItemStack item = enchanted(Map.of(enchant("sharpness", 5), 5), java.util.Set.of());
        var tile = new Vystorm.vystorm_core.screen.MenuBridge.Tile(Component.text("&bSword"), List.of(Component.text("&7Price: 100")), false);
        var out = ScreensBridge.details(settings, item, tile);
        assertEquals("Sword", plain(out.name()));
        assertEquals(2, out.lore().size());
        TranslatableComponent first = firstTranslatable(out.lore().get(0));
        assertEquals("enchantment.minecraft.sharpness", first.key());
        assertEquals("Price: 100", plain(out.lore().get(1)));
    }

    @Test void givenHideEnchantsFlag_whenDetailed_thenNoEnchantLine() {
        Settings settings = Settings.read(new YamlConfiguration(), TestAdapters.BUILT_IN);
        ItemStack item = enchanted(Map.of(enchant("sharpness", 5), 5), java.util.Set.of(ItemFlag.HIDE_ENCHANTS));
        var tile = new Vystorm.vystorm_core.screen.MenuBridge.Tile(Component.text("Sword"), List.of(), false);
        assertSame(tile, ScreensBridge.details(settings, item, tile));
    }

    @Test void givenDetailsOff_whenDetailed_thenNoEnchantLine() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("tooltip-details", false);
        ItemStack item = enchanted(Map.of(enchant("sharpness", 5), 5), java.util.Set.of());
        var tile = new Vystorm.vystorm_core.screen.MenuBridge.Tile(Component.text("Sword"), List.of(), false);
        assertSame(tile, ScreensBridge.details(Settings.read(yaml, TestAdapters.BUILT_IN), item, tile));
    }

    @Test void givenEnchants_whenLine_thenLevelOnlyWhereVanillaShowsIt() {
        Component line = TooltipDetails.enchantLine(TooltipDetails.enchants(
                Map.of(enchant("mending", 1), 1), MAX));
        TranslatableComponent mending = firstTranslatable(line);
        assertEquals("enchantment.minecraft.mending", mending.key());
        assertTrue(mending.children().isEmpty(), "Mending I shows without a level");
        Component curse = TooltipDetails.enchantLine(TooltipDetails.enchants(Map.of(enchant("binding_curse", 1), 1), MAX));
        assertEquals(NamedTextColor.RED, firstTranslatable(curse).color());
        assertEquals("enchantment.level.3", ((TranslatableComponent) TooltipDetails.level(3)).key());
        assertEquals("12", ((TextComponent) TooltipDetails.level(12)).content());
    }

    @Test void givenTicks_whenDuration_thenMinutesAndSeconds() {
        assertEquals("3:00", TooltipDetails.duration(3600));
        assertEquals("0:45", TooltipDetails.duration(900));
        assertNull(TooltipDetails.duration(1));
        assertNull(TooltipDetails.duration(-1));
        assertEquals("potion.potency.1", ((TranslatableComponent) TooltipDetails.potency(2)).key());
    }

    @Test void givenLines_whenBuilt_thenNotItalic() {
        Component line = TooltipDetails.enchantLine(TooltipDetails.enchants(Map.of(enchant("sharpness", 5), 2), MAX));
        assertEquals(TextDecoration.State.FALSE, line.decoration(TextDecoration.ITALIC));
    }

    /** Enchantment cannot be mocked (it reads the server's registry): a keyed stand-in with its highest level. */
    record FakeEnchant(NamespacedKey getKey, int max) implements org.bukkit.Keyed {
        @Override public NamespacedKey getKey() { return getKey; }
    }

    private static FakeEnchant enchant(String key, int max) { return new FakeEnchant(NamespacedKey.minecraft(key), max); }

    private static final java.util.function.ToIntFunction<Object> MAX = e -> ((FakeEnchant) e).max();

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static ItemStack enchanted(Map<?, Integer> enchants, java.util.Set<ItemFlag> flags) {
        ItemStack item = mock(ItemStack.class);
        ItemMeta meta = mock(ItemMeta.class);
        when(item.hasItemMeta()).thenReturn(true);
        when(item.getItemMeta()).thenReturn(meta);
        when(meta.getEnchants()).thenReturn((Map) enchants);
        when(meta.getItemFlags()).thenReturn(flags);
        return item;
    }
}
