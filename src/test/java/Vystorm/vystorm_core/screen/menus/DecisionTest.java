package Vystorm.vystorm_core.screen.menus;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Set;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

/** Which menus become screens, per plugin switch, title list, always-chest list and learned storage menus. */
class DecisionTest {
    static final List<String> DELUXE = List.of("com.extendedclip.deluxemenus.menu.MenuHolder");

    static Settings settings(String yaml) throws Exception {
        YamlConfiguration config = new YamlConfiguration();
        config.loadFromString(yaml);
        return Settings.read(config, TestAdapters.BUILT_IN);
    }

    @Test void givenDefaults_whenSupportedMenusOpen_thenAdaptersTakeThem() throws Exception {
        Settings s = settings("");
        Decision deluxe = Decision.decide(s, "DeluxeMenus", DELUXE, "Server menu", Set.of());
        assertTrue(deluxe.screen());
        assertEquals("DeluxeMenus", deluxe.adapter().plugin());
        assertTrue(Decision.decide(s, "Quests", List.of(), "Quests", Set.of()).screen(), "Quests menus have no holder");
        assertTrue(Decision.decide(s, "CrazyAuctions", List.of("com.badbones69.crazyauctions.controllers.AuctionMenu"), "Auction House", Set.of()).screen());
        assertEquals("other-plugin", Decision.decide(s, "SomeShop", List.of("x.ShopHolder"), "Shop", Set.of()).reason());
    }

    @Test void givenSwitchOff_whenMenuOpens_thenChestAlsoForUnknownHolders() throws Exception {
        Settings s = settings("plugins:\n  DeluxeMenus:\n    enabled: false\n");
        assertEquals(new Decision(false, TestAdapters.of("DeluxeMenus"), "switched-off"), Decision.decide(s, "DeluxeMenus", DELUXE, "Menu", Set.of()));
        assertFalse(Decision.decide(s, "DeluxeMenus", List.of("other.Holder"), "Menu", Set.of()).screen(),
                "a switched-off plugin never falls through to other-plugins");
        assertTrue(Decision.decide(s, "Quests", List.of(), "Quests", Set.of()).screen());
    }

    @Test void givenTitleLists_whenTitleMatches_thenChest() throws Exception {
        Settings s = settings("plugins:\n  DeluxeMenus:\n    exclude-titles: [Bank]\nother-plugins:\n  exclude-titles: ['backpack']\n");
        assertEquals("title-excluded", Decision.decide(s, "DeluxeMenus", DELUXE, "Player BANK (1/2)", Set.of()).reason());
        assertTrue(Decision.decide(s, "DeluxeMenus", DELUXE, "Warps", Set.of()).screen());
        assertFalse(Decision.decide(s, "Other", List.of(), "My Backpack", Set.of()).screen());
    }

    @Test void givenOtherPluginsOff_whenUnknownPluginOpens_thenChestButAdaptersStay() throws Exception {
        Settings s = settings("other-plugins:\n  enabled: false\n");
        assertEquals("other-plugins-off", Decision.decide(s, "SomeShop", List.of(), "Shop", Set.of()).reason());
        assertTrue(Decision.decide(s, "DeluxeMenus", DELUXE, "Menu", Set.of()).screen());
        assertFalse(Decision.decide(s, "DeluxeMenus", List.of("not.Its.Holder"), "Menu", Set.of()).screen(),
                "an unrecognised DeluxeMenus inventory counts as an other-plugin menu");
    }

    @Test void givenAlwaysChestAndLearned_whenMenuOpens_thenChest() throws Exception {
        Settings s = settings("");
        assertEquals("always-chest", Decision.decide(s, "playervaults", List.of("com.drtshock.playervaults.vaultmanagement.VaultHolder"), "Vault #1", Set.of()).reason());
        String key = Decision.storageKey("SomeShop", List.of("x.Holder", "x.Base"), "Shop");
        assertEquals("SomeShop|x.Holder|Shop", key);
        assertEquals("storage", Decision.decide(s, "SomeShop", List.of("x.Holder", "x.Base"), "Shop", Set.of(key)).reason());
        assertTrue(Decision.decide(s, "SomeShop", List.of("x.Holder", "x.Base"), "Other title", Set.of(key)).screen(),
                "one storage menu must not turn the plugin's other menus with the same holder into chests");
        assertEquals("Quests|-|Quests", Decision.storageKey("Quests", List.of(), " Quests "));
        assertTrue(Decision.decide(s, "Quests", List.of(), "Daily quests", Set.of("Quests|-|Quests")).screen(), "only the same title");
    }

    @Test void givenEmptyAlwaysChestList_whenRead_thenNothingIsForced() throws Exception {
        assertEquals(List.of(), settings("always-chest: []\n").alwaysChest());
        assertEquals(Settings.DEFAULT_ALWAYS_CHEST, settings("").alwaysChest());
    }

    // 54 slots: true = empty, else the item kind
    static Decision.Slots slots(int size, java.util.Map<Integer, String> items) {
        return Decision.Slots.of(size, slot -> !items.containsKey(slot), slot -> "pane".equals(items.get(slot)), slot -> "button".equals(items.get(slot)));
    }

    @Test void givenKnownInputTitles_whenWindowOpens_thenChestForEveryPlugin() throws Exception {
        Settings s = settings("");
        assertEquals("input-window", Decision.decide(s, "Essentials", List.of("org.bukkit.craftbukkit.entity.CraftPlayer"), "Disposal", Set.of()).reason());
        assertEquals("input-window", Decision.decide(s, "CMI", List.of(), "Kit Editor (starter)", Set.of()).reason());
        assertEquals("input-window", Decision.decide(s, "CMI", List.of(), "Steve's Ender Chest", Set.of()).reason());
        assertEquals("input-window", Decision.decide(s, "DeluxeMenus", DELUXE, "Trash", Set.of()).reason(), "titles come before the adapters");
        assertTrue(Decision.decide(s, "CMI", List.of(), "Kits", Set.of()).screen(), "the kit LIST stays a screen");
        Settings off = settings("chest-for-input-windows: false\n");
        assertTrue(Decision.decide(off, "Essentials", List.of(), "Disposal", Set.of()).screen());
        Settings own = settings("input-window-titles: [Mailbox]\n");
        assertEquals("input-window", Decision.decide(own, "Mail", List.of(), "My mailbox", Set.of()).reason());
        assertTrue(Decision.decide(own, "Essentials", List.of(), "Disposal", Set.of()).screen(), "an own list replaces the defaults");
    }

    @Test void givenInputLikeContents_whenOtherPluginOpens_thenChestUnlessAdapterOrButtons() throws Exception {
        Settings s = settings("");
        Decision.Slots empty = slots(54, java.util.Map.of());
        assertTrue(empty.looksLikeInput());
        assertEquals("input-slots", Decision.decide(s, "SomeShop", List.of(), "Sell", Set.of(), empty).reason());
        Decision.Slots plainItems = slots(27, java.util.Map.of(0, "item", 1, "item"));
        assertEquals("input-slots", Decision.decide(s, "Vaults", List.of(), "Locker", Set.of(), plainItems).reason());
        // a button menu: named items, many empty slots (Towny plot types, CMI kit list)
        Decision.Slots buttons = slots(54, java.util.Map.of(0, "button", 1, "button", 2, "button"));
        assertFalse(buttons.looksLikeInput());
        assertTrue(Decision.decide(s, "Towny", List.of("com.palmergames.bukkit.towny.object.gui.SelectionGUI"), "Select PlotType", Set.of(), buttons).screen());
        // panes = a designed menu
        Decision.Slots panes = slots(27, java.util.Map.of(0, "pane", 26, "pane"));
        assertFalse(panes.looksLikeInput());
        // kit editor / inventory editor: named controls, the kit's real items, free rows to put more in
        Decision.Slots editor = slots(54, java.util.Map.of(0, "button", 1, "button", 2, "pane", 8, "button", 18, "item"));
        assertTrue(editor.looksLikeInput());
        assertEquals("input-slots", Decision.decide(s, "CMILib", List.of(), "Starter", Set.of(), editor).reason());
        // only the border is free: no room to put things in the middle
        java.util.Map<Integer, String> full = new java.util.HashMap<>();
        for (int i = 0; i < 27; i++) if (i / 9 == 1 && i % 9 > 0 && i % 9 < 8) full.put(i, "item");
        assertFalse(slots(27, full).looksLikeInput());
        assertTrue(slots(9, java.util.Map.of()).looksLikeInput(), "one-row windows: any free slot counts");
        assertFalse(Decision.Slots.UNKNOWN.looksLikeInput());
        assertTrue(Decision.decide(s, "DeluxeMenus", DELUXE, "Server menu", Set.of(), empty).screen(), "an adapter says it is a button menu");
        assertTrue(Decision.decide(settings("chest-for-input-windows: false\n"), "SomeShop", List.of(), "Sell", Set.of(), empty).screen());
    }
}
