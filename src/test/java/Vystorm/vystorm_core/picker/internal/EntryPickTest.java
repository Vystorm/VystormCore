package Vystorm.vystorm_core.picker.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import Vystorm.vystorm_core.compat.registry.RegistryEntry;
import Vystorm.vystorm_core.compat.registry.RegistryKind;
import Vystorm.vystorm_core.compat.registry.internal.RegistryCatalog;
import Vystorm.vystorm_core.compat.registry.internal.VanillaLanguage;
import Vystorm.vystorm_core.panel.PanelTesting;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.internal.ScreenLayoutTesting;
import Vystorm.vystorm_core.picker.EntryPick;
import Vystorm.vystorm_core.picker.PickReturn;
import Vystorm.vystorm_core.screen.ScreenWidget;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TranslatableComponent;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

/** Item and registry picker (0.74.0): the model, the panel through the schema and the screen layout, the chest plan. */
class EntryPickTest {
    static RegistryEntry entry(RegistryKind kind, String id, String key, int max) {
        Map<String, String> texts = key == null ? Map.of() : Map.of(key, RegistryCatalog.nameFromId(id));
        VanillaLanguage lang = new VanillaLanguage() {
            @Override public boolean has(String k) { return texts.containsKey(k); }
            @Override public String get(String k) { return texts.get(k); }
        };
        return RegistryCatalog.entry(kind, new RegistryCatalog.Raw("minecraft:" + id, key, max), lang, x -> true);
    }

    static List<RegistryEntry> items(int n) {
        List<RegistryEntry> out = new ArrayList<>();
        out.add(entry(RegistryKind.ITEM, "diamond_sword", "item.minecraft.diamond_sword", 0));
        out.add(entry(RegistryKind.ITEM, "stone", "block.minecraft.stone", 0));
        out.add(entry(RegistryKind.ITEM, "apple", "item.minecraft.apple", 0));
        for (int i = 0; i < n; i++) out.add(entry(RegistryKind.ITEM, "test_block_" + i, null, 0));
        return out;
    }

    static EntryPickModel.Tab category(String id) {
        return switch (id) {
            case "minecraft:diamond_sword" -> EntryPickModel.Tab.TOOLS;
            case "minecraft:apple" -> EntryPickModel.Tab.FOOD;
            default -> EntryPickModel.Tab.BLOCKS;
        };
    }

    static EntryPickModel itemModel(int extra) {
        return new EntryPickModel(RegistryKind.ITEM, items(extra), EntryPickTest::category, List.of(entry(RegistryKind.ITEM, "stone", "block.minecraft.stone", 0)),
                64, 0, List.of("minecraft:apple"), List.of("minecraft:stone"));
    }

    static List<RegistryEntry> effects() {
        return List.of(entry(RegistryKind.EFFECT, "speed", "effect.minecraft.speed", 0), entry(RegistryKind.EFFECT, "slowness", "effect.minecraft.slowness", 0),
                entry(RegistryKind.EFFECT, "haste", "effect.minecraft.haste", 0));
    }

    static Player viewer() {
        Player p = mock(Player.class);
        when(p.getUniqueId()).thenReturn(java.util.UUID.fromString("00000000-0000-0000-0000-000000000042"));
        when(p.getName()).thenReturn("Admin1");
        return p;
    }

    static EntryPickFlow flow(EntryPick pick, EntryPickModel model) {
        return new EntryPickFlow(mock(Plugin.class), viewer(), pick, PickReturn.none(), model, List.of(), "e1", 0, f -> { });
    }

    static JsonObject render(EntryPickFlow flow) {
        return PanelTesting.render("vystorm_core:entry-pick", EntryPickPanel.build(flow, flow.viewer, new EntryPickPanel.Handlers(null, flow)), flow.viewer);
    }

    @Test
    void givenItemModel_whenTabsSearchAndPages_thenItShowsWhatEachTabHolds() {
        EntryPickModel m = itemModel(100);
        assertEquals(List.of(EntryPickModel.Tab.ALL, EntryPickModel.Tab.BLOCKS, EntryPickModel.Tab.TOOLS, EntryPickModel.Tab.FOOD, EntryPickModel.Tab.OTHER,
                EntryPickModel.Tab.RECENT, EntryPickModel.Tab.FAVOURITES, EntryPickModel.Tab.INVENTORY), m.tabs());
        assertEquals(103, m.shown().size());
        assertEquals(2, m.pages(EntryPickModel.SCREEN_PAGE));
        m.tab(EntryPickModel.Tab.FOOD);
        assertEquals(List.of("minecraft:apple"), m.shown().stream().map(c -> c.entry().id()).toList());
        m.tab(EntryPickModel.Tab.FAVOURITES);
        assertEquals(List.of("minecraft:stone"), m.shown().stream().map(c -> c.entry().id()).toList());
        m.tab(EntryPickModel.Tab.INVENTORY);
        assertEquals("h0", m.shown().getFirst().key(), "inventory stacks are their own choices");
        m.query("sword");
        assertEquals(EntryPickModel.Tab.INVENTORY, m.tab(), "a search inside the inventory stays there");
        assertTrue(m.shown().isEmpty());
        m.tab(EntryPickModel.Tab.TOOLS);
        m.query("dia");
        assertEquals(EntryPickModel.Tab.ALL, m.tab(), "a new search goes to the whole list");
        assertEquals("minecraft:diamond_sword", m.shown().getFirst().entry().id());
        assertTrue(m.choose("minecraft:diamond_sword"));
        m.amount(500);
        assertEquals(64, m.amount(), "amount capped by the pick");
        assertFalse(m.choose("minecraft:stone"), "only shown entries can be chosen");
    }

    @Test
    void givenRegistryModels_whenLevelsAndMemory_thenEnchantmentsKeepTheirOwnMaximumAndRecentMovesUp() {
        EntryPickModel ench = new EntryPickModel(RegistryKind.ENCHANTMENT, List.of(entry(RegistryKind.ENCHANTMENT, "sharpness", "enchantment.minecraft.sharpness", 5),
                entry(RegistryKind.ENCHANTMENT, "mending", "enchantment.minecraft.mending", 1)), null, List.of(), 1, 0, List.of(), List.of());
        assertEquals(List.of(EntryPickModel.Tab.ALL, EntryPickModel.Tab.RECENT, EntryPickModel.Tab.FAVOURITES), ench.tabs());
        ench.choose("minecraft:sharpness");
        ench.level(9);
        assertEquals(5, ench.level(), "sharpness stops at V");
        ench.choose("minecraft:mending");
        assertEquals(1, ench.level(), "a level above the new entry's maximum is lowered");
        EntryPickModel eff = new EntryPickModel(RegistryKind.EFFECT, effects(), null, List.of(), 1, 0, List.of(), List.of());
        eff.choose("minecraft:speed");
        eff.level(300);
        assertEquals(255, eff.level());
        eff.seconds(-1);
        assertEquals(-1, eff.seconds(), "infinite");
        for (int i = 0; i < 30; i++) eff.used("minecraft:x" + i);
        eff.used("minecraft:speed");
        assertEquals("minecraft:speed", eff.recent().getFirst());
        assertEquals(EntryPickModel.MAX_RECENT, eff.recent().size());
        eff.toggleFavourite("minecraft:haste");
        assertTrue(eff.favourite("minecraft:haste"));
        eff.toggleFavourite("minecraft:haste");
        assertFalse(eff.favourite("minecraft:haste"));
    }

    @Test
    void givenItemPicker_whenRendered_thenSchemaAcceptsItAndTheScreenShowsTheGridSearchAndCard() {
        EntryPickModel m = itemModel(60);
        m.choose("minecraft:diamond_sword");
        m.amount(16);
        EntryPickFlow flow = flow(EntryPick.items("Give item").onPick((v, p) -> Result.ok()).build(), m);
        JsonObject doc = render(flow);
        List<String> ids = PanelTesting.ids(doc);
        assertTrue(ids.containsAll(List.of("search", "tab", "e-0", "e-53", "amount", "favourite", "back", "done", "next")), ids.toString());
        assertFalse(ids.contains("e-54"), "54 items per screen page");
        List<ScreenWidget> widgets = ScreenLayoutTesting.widgets(doc);
        long icons = widgets.stream().filter(w -> w.kind() == ScreenWidget.Kind.ICON).count();
        assertTrue(icons >= 55, "54 grid icons and the card icon: " + icons);
        assertTrue(widgets.stream().anyMatch(w -> ScreenLayoutTesting.text(w).equals("16")), "amount in the card");
        ScreenWidget name = widgets.stream().filter(w -> w.text() instanceof TranslatableComponent t && t.key().equals("item.minecraft.diamond_sword"))
                .findFirst().orElseThrow(() -> new AssertionError("the card's name is a translatable component"));
        assertEquals("Diamond Sword", ((TranslatableComponent) name.text()).fallback(), "English fallback");
    }

    @Test
    void givenEffectPicker_whenRendered_thenRowsCarryTranslatedNamesLevelAndDurationChips() {
        EntryPickModel m = new EntryPickModel(RegistryKind.EFFECT, effects(), null, List.of(), 1, 0, List.of(), List.of());
        m.choose("minecraft:speed");
        m.level(2);
        EntryPickFlow flow = flow(EntryPick.of(RegistryKind.EFFECT, "Add effect").onPick((v, p) -> Result.ok()).build(), m);
        JsonObject doc = render(flow);
        List<String> ids = PanelTesting.ids(doc);
        assertTrue(ids.containsAll(List.of("e-0", "e-2", "r-0", "level", "duration", "done")), ids.toString());
        assertFalse(ids.contains("amount"));
        List<ScreenWidget> widgets = ScreenLayoutTesting.widgets(doc);
        long translated = widgets.stream().filter(w -> w.text() instanceof TranslatableComponent t && t.key().startsWith("effect.minecraft.")).count();
        assertEquals(4, translated, "three rows and the card name are client-translated");
        assertTrue(widgets.stream().anyMatch(w -> ScreenLayoutTesting.text(w).equals("minecraft:speed")), "the id under the name");
        assertTrue(widgets.stream().anyMatch(ScreenWidget::selected), "the chosen duration chip");
        assertTrue(widgets.stream().anyMatch(w -> ScreenLayoutTesting.text(w).equals("2")), "level 2");
    }

    @Test
    void givenItemPick_whenTheChestIsPlanned_thenItemsKeepTheirOwnNameAndTheControlRowIsComplete() {
        EntryPickModel m = itemModel(60);
        m.choose("minecraft:stone");
        EntryPickFlow flow = flow(EntryPick.items("Give item").onPick((v, p) -> Result.ok()).build(), m);
        List<EntryPickChest.Tile> tiles = EntryPickChest.plan(flow, PickerRuntime.lang(), flow.viewer);
        assertEquals(45, tiles.stream().filter(t -> t.entryKey() != null).count(), "45 entries per chest page");
        assertTrue(tiles.stream().filter(t -> t.entryKey() != null).allMatch(t -> t.name() == null), "the client names item tiles itself");
        List<Integer> controls = tiles.stream().filter(t -> t.entryKey() == null).map(EntryPickChest.Tile::slot).sorted().toList();
        assertEquals(List.of(EntryPickChest.TAB, EntryPickChest.SEARCH, EntryPickChest.LESS, EntryPickChest.CHOSEN, EntryPickChest.MORE,
                EntryPickChest.EXTRA, EntryPickChest.BACK, EntryPickChest.NEXT), controls);
        EntryPickChest.Tile chosen = tiles.stream().filter(t -> t.slot() == EntryPickChest.CHOSEN).findFirst().orElseThrow();
        assertEquals("minecraft:stone", chosen.item());
        assertTrue(chosen.glint());
        Component label = EntryPickChest.label(m.chosen().entry());
        assertInstanceOf(TranslatableComponent.class, label, "other tiles carry the translation key");
    }

    @Test
    void givenItemPickWithMaxAmountOne_whenAnEntryIsChosen_thenThePanelRendersWithoutAnAmountFieldAndThePickNeedsNoValue() {
        // client proof 26.3: VystormBuild's block picker uses maxAmount(1); the amount field 1..1 broke the schema ("range invalid")
        EntryPickModel m = new EntryPickModel(RegistryKind.ITEM, items(5), EntryPickTest::category, List.of(entry(RegistryKind.ITEM, "stone", "block.minecraft.stone", 0)),
                1, 0, List.of(), List.of());
        m.tab(EntryPickModel.Tab.INVENTORY);
        assertTrue(m.choose("h0"));
        EntryPickFlow flow = flow(EntryPick.items("Block").maxAmount(1).onPick((v, p) -> Result.ok()).build(), m);
        JsonObject doc = assertDoesNotThrow(() -> render(flow));
        List<String> ids = PanelTesting.ids(doc);
        assertFalse(ids.contains("amount"), "no amount field for a single possible amount: " + ids);
        assertTrue(ids.contains("done"));
        assertFalse(m.needsValue(), "nothing to set: a click on an entry finishes the pick");
        m.tab(EntryPickModel.Tab.ALL);
        assertTrue(m.choose("minecraft:diamond_sword"));
        assertDoesNotThrow(() -> render(flow));
        assertTrue(itemModel(0).needsValue(), "amounts 1..64 still need the card");
    }

    @Test
    void givenABlockFilter_whenTheInventoryTabIsFilled_thenOnlyStacksTheFilterAllowsAreListed() {
        org.bukkit.inventory.ItemStack stone = mock(org.bukkit.inventory.ItemStack.class), pickaxe = mock(org.bukkit.inventory.ItemStack.class),
                broken = mock(org.bukkit.inventory.ItemStack.class);
        Map<org.bukkit.inventory.ItemStack, RegistryEntry> ids = Map.of(stone, entry(RegistryKind.ITEM, "stone", "block.minecraft.stone", 0),
                pickaxe, entry(RegistryKind.ITEM, "diamond_pickaxe", "item.minecraft.diamond_pickaxe", 0),
                broken, entry(RegistryKind.ITEM, "broken", null, 0));
        List<org.bukkit.inventory.ItemStack> out = EntryPickRuntime.allowed(List.of(pickaxe, stone, broken), ids::get, e -> {
            if (e.id().equals("minecraft:broken")) throw new IllegalStateException("filter failed");
            return !e.id().endsWith("pickaxe");
        });
        assertEquals(List.of(stone), out, "the pickaxe is no block; a failing filter drops the stack");
    }

    @Test
    void givenEnchantmentWithMaximumLevelOne_whenChosen_thenThePanelRendersWithoutALevelField() {
        EntryPickModel m = new EntryPickModel(RegistryKind.ENCHANTMENT, List.of(entry(RegistryKind.ENCHANTMENT, "sharpness", "enchantment.minecraft.sharpness", 5),
                entry(RegistryKind.ENCHANTMENT, "mending", "enchantment.minecraft.mending", 1)), null, List.of(), 1, 0, List.of(), List.of());
        EntryPickFlow flow = flow(EntryPick.of(RegistryKind.ENCHANTMENT, "Add enchantment").onPick((v, p) -> Result.ok()).build(), m);
        m.choose("minecraft:mending");
        List<String> ids = PanelTesting.ids(assertDoesNotThrow(() -> render(flow)));
        assertFalse(ids.contains("level"), ids.toString());
        m.choose("minecraft:sharpness");
        assertTrue(PanelTesting.ids(render(flow)).contains("level"), "sharpness keeps its level field");
        assertTrue(m.needsValue(), "enchantments may have levels: the card stays");
        EntryPickModel effOne = new EntryPickModel(RegistryKind.EFFECT, effects(), null, List.of(), 1, 1, List.of(), List.of());
        effOne.choose("minecraft:speed");
        EntryPickFlow f2 = flow(EntryPick.of(RegistryKind.EFFECT, "Add effect").onPick((v, p) -> Result.ok()).build(), effOne);
        List<String> effIds = PanelTesting.ids(assertDoesNotThrow(() -> render(f2)));
        assertFalse(effIds.contains("level"), "an effect pick capped at level 1 has no level field");
        assertTrue(effIds.contains("duration"));
    }
}
