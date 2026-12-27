package Vystorm.vystorm_core.screen.menus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import org.bukkit.Material;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

/** Core's general menu bridge (0.90.0), the add-on precedence and the takeover of VystormScreensBridge 1.0.0. */
class MenuBridgeCoreTest {
    private static final List<String> DELUXE = List.of("com.extendedclip.deluxemenus.menu.MenuHolder");

    private static YamlConfiguration yaml(String text) throws InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(text);
        return yaml;
    }

    private static YamlConfiguration coreConfig() {
        return YamlConfiguration.loadConfiguration(new InputStreamReader(
                MenuBridgeCoreTest.class.getResourceAsStream("/config.yml"), StandardCharsets.UTF_8));
    }

    @Test void givenCoresDefaultConfig_whenTheSectionIsRead_thenItMatchesTheBuiltInDefaults() {
        Settings shipped = Settings.core(coreConfig().getConfigurationSection("menu-bridge"));
        Settings missing = Settings.core(null);
        assertEquals(missing, shipped, "config.yml and the defaults in code agree");
        assertEquals(Set.of(), shipped.switchedOn(), "a fresh install switches no plugin on");
        assertEquals(Settings.DEFAULT_ALWAYS_CHEST, shipped.alwaysChest());
        assertEquals(Settings.DEFAULT_INPUT_TITLES, shipped.inputWindowTitles());
        assertNull(shipped.adapter("DeluxeMenus"), "Core has no adapters of its own");
        for (var sw : Vystorm.vystorm_core.lifecycle.CoreSwitches.Switch.values())
            assertFalse(sw.path.startsWith("menu-bridge"), "no global switch: the per-plugin list replaces it");
    }

    @Test void givenTheDefaults_whenAnyOtherPluginsMenuOpens_thenNothingIsBridged() throws Exception {
        Settings fresh = Settings.core(coreConfig().getConfigurationSection("menu-bridge"));
        for (String owner : List.of("SomeShop", "DeluxeMenus", "Quests", "CrazyAuctions"))
            assertEquals(new Decision(false, null, "not-switched-on"), Decision.decide(fresh, owner, List.of(), "Shop", Set.of()), owner);
        Settings legacy = Settings.core(yaml("enabled: true\n"));
        assertEquals("not-switched-on", Decision.decide(legacy, "SomeShop", List.of(), "Shop", Set.of()).reason(),
                "the old global key does not switch anything on");
    }

    @Test void givenOnePluginSwitchedOn_whenMenusOpen_thenOnlyThatPluginIsBridged() throws Exception {
        Settings one = Settings.core(yaml("plugins:\n  SomeShop: true\n  Quests: false\n"));
        assertTrue(Decision.decide(one, "SomeShop", List.of(), "Shop", Set.of()).screen());
        assertTrue(Decision.decide(one, "someshop", List.of(), "Shop", Set.of()).screen(), "names compare without case");
        assertEquals("not-switched-on", Decision.decide(one, "Quests", List.of(), "Quests", Set.of()).reason(), "listed false");
        assertEquals("not-switched-on", Decision.decide(one, "OtherShop", List.of(), "Shop", Set.of()).reason(), "not listed");
        Settings titles = Settings.core(yaml("plugins: {SomeShop: true}\nexclude-titles: [Bank]\n"));
        assertEquals("title-excluded", Decision.decide(titles, "SomeShop", List.of(), "My bank", Set.of()).reason());
        Settings vaults = Settings.core(yaml("plugins: {PlayerVaults: true}\n"));
        assertEquals("always-chest", Decision.decide(vaults, "PlayerVaults", List.of(), "Vault", Set.of()).reason(),
                "storage plugins stay chests even when switched on");
        assertEquals(Set.of("someshop"), one.switchedOn());
    }

    @Test void givenAnAddonTarget_whenTheListSwitchesItOnOrOff_thenTheAddonStillDecides() throws Exception {
        Predicate<String> covered = owner -> owner.equals("DeluxeMenus");
        for (String text : List.of("plugins: {DeluxeMenus: true}\n", "plugins: {DeluxeMenus: false}\n", "plugins: {}\n"))
            assertEquals("add-on", Decision.decide(Settings.core(yaml(text)), "DeluxeMenus", DELUXE, "Menu", Set.of(), Decision.Slots.UNKNOWN, covered).reason(), text);
        Settings addon = Settings.addon(new YamlConfiguration(), ChestAdapter.of("DeluxeMenus", DELUXE.get(0)));
        assertEquals("adapter", Decision.decide(addon, "DeluxeMenus", DELUXE, "Menu", Set.of()).reason(),
                "the add-on's own bridge is not limited by Core's list");
    }

    @Test void givenInstalledPlugins_whenTheSwitchMenuIsBuilt_thenCorePluginsAreLeftOutAndSeenPluginsComeFirst() {
        assertTrue(MenuAddonsRuntime.usesCore(List.of("vystorm_core"), List.of(), "vystorm_core"));
        assertTrue(MenuAddonsRuntime.usesCore(List.of(), List.of("Vystorm_Core"), "vystorm_core"));
        assertFalse(MenuAddonsRuntime.usesCore(List.of("Vault"), null, "vystorm_core"));
        var a = new MenuAddonsRuntime.Candidate("Alpha", false, null, 0, 0);
        var b = new MenuAddonsRuntime.Candidate("beta", true, null, 1, 2);
        var c = new MenuAddonsRuntime.Candidate("Gamma", false, null, 0, 7);
        var d = new MenuAddonsRuntime.Candidate("Delta", false, null, 0, 0);
        assertEquals(List.of(c, b, a, d), MenuAddonsRuntime.order(List.of(a, b, c, d)));
        assertEquals(List.of("menu", "on", "off", "status", "reload", "forget"), MenuAddonsRuntime.SUBCOMMANDS);
    }

    @Test void givenAnAddonIsRegistered_whenCoreJudgesItsTargetsMenu_thenCoreDeclinesOnlyThatTarget() throws Exception {
        Settings core = Settings.core(yaml("plugins: {SomeShop: true, DeluxeMenus: true}\n"));
        Predicate<String> covered = owner -> owner.equals("DeluxeMenus");
        assertEquals(new Decision(false, null, "add-on"), Decision.decide(core, "DeluxeMenus", DELUXE, "Server menu", Set.of(), Decision.Slots.UNKNOWN, covered));
        assertEquals("other-plugin", Decision.decide(core, "SomeShop", List.of(), "Shop", Set.of(), Decision.Slots.UNKNOWN, covered).reason());
        assertTrue(Decision.decide(core, "DeluxeMenus", DELUXE, "Server menu", Set.of(), Decision.Slots.UNKNOWN, owner -> false).screen(),
                "without the add-on Core shows DeluxeMenus like any other plugin");
        assertEquals("add-on", Decision.decide(Settings.core(yaml("plugins: {DeluxeMenus: true}\nalways-chest: [DeluxeMenus]\n")), "DeluxeMenus", DELUXE, "Menu", Set.of(),
                Decision.Slots.UNKNOWN, covered).reason(), "the add-on rule comes first: one menu is judged once");
    }

    @Test void givenAChestAddonsConfig_whenItsTargetsMenusOpen_thenItsSwitchAndTitlesCountForAllOfThem() throws Exception {
        ChestAdapter deluxe = ChestAdapter.of("DeluxeMenus", DELUXE.get(0));
        Settings on = Settings.addon(new YamlConfiguration(), deluxe);
        assertEquals("adapter", Decision.decide(on, "DeluxeMenus", DELUXE, "Server menu", Set.of()).reason());
        assertEquals("other-plugin", Decision.decide(on, "DeluxeMenus", List.of("other.Holder"), "Menu", Set.of()).reason());
        assertNull(on.adapter("Quests"), "an add-on knows only its own adapter");
        Settings excluded = Settings.addon(yaml("exclude-titles: [Bank]\n"), deluxe);
        assertEquals("title-excluded", Decision.decide(excluded, "DeluxeMenus", DELUXE, "Player BANK", Set.of()).reason());
        assertEquals("title-excluded", Decision.decide(excluded, "DeluxeMenus", List.of("other.Holder"), "Bank 2", Set.of()).reason());
        Settings off = Settings.addon(yaml("enabled: false\n"), deluxe);
        assertEquals("switched-off", Decision.decide(off, "DeluxeMenus", DELUXE, "Server menu", Set.of()).reason());
        assertFalse(Decision.decide(off, "DeluxeMenus", List.of("other.Holder"), "Menu", Set.of()).screen());
    }

    @Test void givenAChestAdapter_whenBuilt_thenNameIsCheckedAndHoldersMatchTheChain() {
        ChestAdapter quests = ChestAdapter.of("Quests");
        assertTrue(quests.matches("quests", List.of()), "no holder: every menu of the plugin counts");
        assertFalse(quests.matches("QuestsPlus", List.of()));
        ChestAdapter deluxe = ChestAdapter.of("DeluxeMenus", DELUXE.get(0));
        assertTrue(deluxe.matches("DeluxeMenus", List.of("a.Sub", DELUXE.get(0))));
        assertFalse(deluxe.matches("DeluxeMenus", List.of("a.Other")));
        assertThrows(IllegalArgumentException.class, () -> ChestAdapter.of(" "));
    }

    @Test void givenA100Config_whenCoreTakesItOver_thenOtherPluginsSharedKeysAndAlwaysChestMoveIntoMenuBridge() throws Exception {
        YamlConfiguration old = yaml("""
                plugins:
                  DeluxeMenus:
                    enabled: false
                format-text: false
                always-chest: [PlayerVaults]
                other-plugins:
                  enabled: false
                  exclude-titles: [Bank]
                command-menus:
                  own-windows: false
                """);
        Map<String, Object> values = Migration.core(old);
        assertEquals(Map.of("exclude-titles", List.of("Bank"), "always-chest", List.of("PlayerVaults"), "format-text", false), values);
        YamlConfiguration section = new YamlConfiguration();
        values.forEach(section::set);
        Settings settings = Settings.core(section);
        assertEquals(Set.of(), settings.switchedOn());
        Map<String, Object> wasOn = Migration.core(yaml("other-plugins:\n  enabled: true\n"));
        assertFalse(wasOn.containsKey("enabled"), "1.0.0's 'all other plugins on' is not taken over");
        YamlConfiguration onSection = new YamlConfiguration();
        wasOn.forEach(onSection::set);
        assertEquals("not-switched-on", Decision.decide(Settings.core(onSection), "SomeShop", List.of(), "Shop", Set.of()).reason(),
                "the takeover switches no plugin on");
        assertFalse(settings.formatText());
        assertEquals(List.of("bank"), settings.otherExcludeTitles());
        assertEquals(Map.of(), Migration.core(new YamlConfiguration()), "a fresh server takes nothing over");
        Map<String, Object> chest = Migration.chest(old, ChestAdapter.of("DeluxeMenus", DELUXE.get(0)));
        assertEquals(false, chest.get("enabled"), "the add-on still gets its own switch from the same file");
    }

    @Test void givenAnAdaptersTileHints_whenTilesAreDrawn_thenBackgroundAndItsOwnNavigationFollowThem() {
        ChestAdapter crates = ChestAdapter.of("CrazyCrates").navigation("back", "Crate Menu").fillers("black_stained_glass").hiddenNames("-");
        assertEquals("back", crates.navigation().get("crate menu"));
        assertTrue(crates.hides("BLACK_STAINED_GLASS", "  "));
        assertFalse(crates.hides("BLACK_STAINED_GLASS", "Diamond key"), "a named tile of a filler type stays");
        assertTrue(crates.hides("STONE", "-"));
        assertEquals(Navigation.BACK, crates.navigationOf("CRATE MENU"));
        assertEquals(crates, ChestAdapter.of("CrazyCrates").navigation("back", "crate menu").fillers("BLACK_STAINED_GLASS").hiddenNames("-"));
        assertThrows(IllegalArgumentException.class, () -> ChestAdapter.of("X").navigation("sideways", "a"));
        var label = (java.util.function.Function<Navigation, net.kyori.adventure.text.Component>) k -> net.kyori.adventure.text.Component.text(k.langKey);
        var named = new Vystorm.vystorm_core.screen.MenuBridge.Tile(net.kyori.adventure.text.Component.text("Crate Menu"), List.of(), false);
        var back = ScreensBridge.hinted(crates, "CHEST", named, label);
        assertEquals(net.kyori.adventure.text.Component.text("nav.back"), back.name());
        assertEquals(List.of(named.name()), back.lore(), "the plugin's own name moves into the lore");
        var blank = new Vystorm.vystorm_core.screen.MenuBridge.Tile(net.kyori.adventure.text.Component.text(" "), List.of(), false);
        assertTrue(ScreensBridge.hinted(crates, "BLACK_STAINED_GLASS", blank, label).hidden());
        assertFalse(ScreensBridge.hinted(null, "BLACK_STAINED_GLASS", blank, label).hidden(), "without hints only glass panes are background");
        assertEquals(net.kyori.adventure.text.Component.text("nav.back"), ScreensBridge.hinted(null, "ARROW",
                new Vystorm.vystorm_core.screen.MenuBridge.Tile(net.kyori.adventure.text.Component.text("Return"), List.of(), false), label).name(),
                "Core's own words still apply");
    }

    @Test void givenAnEmptyNamespace_whenLinesAreBuilt_thenNoPrefixIsAdded() {
        CommandMenu menu = new CommandMenu("BentoBox", "bentobox", "", "islandmenu", Material.GRASS_BLOCK, "CHARACTER",
                List.of(CommandAction.use("go", Material.RED_BED, "bskyblock.island.home", "island go")));
        assertEquals(java.util.Optional.of(List.of("island go")), menu.lines(menu.actions().get(0), Map.of(), true));
    }

    @Test void givenABuilderButton_whenMade_thenItHasTheOldShape() {
        CommandAction use = CommandAction.use("home", Material.RED_BED, "essentials.home", "home {home}", CommandAction.Param.list("home", "homes"));
        assertFalse(use.admin());
        assertEquals(List.of("essentials.home"), use.permissions());
        assertTrue(CommandAction.confirmed(use).confirm());
        CommandAction window = CommandAction.window("kits", Material.CHEST, false, List.of(), "kits");
        assertTrue(window.window());
        assertTrue(CommandAction.admin("ban", Material.BARRIER, List.of("x.ban"), "ban {player}", CommandAction.Param.player("player")).admin());
        assertTrue(CommandAction.free("spawn", Material.COMPASS, "spawn").permissions().isEmpty());
        assertEquals(List.of("a", "b"), MenuSource.of(List.of("a", "b")).values(null).orElseThrow());
    }

    @Test void givenCoresLanguageBundles_whenTheFrameworkKeysAreLookedUp_thenEveryLanguageHasThem() {
        YamlConfiguration en = bundle("en");
        assertTrue(en.isConfigurationSection("menu-addons"));
        Set<String> keys = en.getConfigurationSection("menu-addons").getKeys(true);
        for (String must : List.of("cmd.run", "cmd.option.global", "nav.next", "status.header", "switch.adapter", "addon.reloaded", "cmd.windows-switch", "usage-core", "toggle.title", "toggle.intro", "toggle.switched-on", "toggle.addon-badge"))
            assertTrue(keys.contains(must), must);
        for (String language : List.of("de", "fr", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el")) {
            YamlConfiguration other = bundle(language);
            assertEquals(keys, other.getConfigurationSection("menu-addons").getKeys(true), language);
            assertFalse(other.contains("switches.menu-bridge") || other.contains("switch-names.menu-bridge"), language + ": no global switch");
        }
    }

    @Test void givenAnAddonBundle_whenASharedKeyIsAsked_thenCoresMenuAddonsKeyAnswers() throws Exception {
        Vystorm.vystorm_core.lang.Lang own = org.mockito.Mockito.mock(Vystorm.vystorm_core.lang.Lang.class);
        Vystorm.vystorm_core.lang.Lang core = org.mockito.Mockito.mock(Vystorm.vystorm_core.lang.Lang.class);
        org.mockito.Mockito.when(own.has("cmd.essentials.title")).thenReturn(true);
        org.mockito.Mockito.when(own.plain((org.bukkit.command.CommandSender) null, "cmd.essentials.title")).thenReturn("EssentialsX");
        org.mockito.Mockito.when(core.plain((org.bukkit.command.CommandSender) null, "menu-addons.cmd.run")).thenReturn("Run");
        MenuTexts texts = new MenuTexts(own, core);
        assertEquals("EssentialsX", texts.plain(null, "cmd.essentials.title"));
        assertEquals("Run", texts.plain(null, "cmd.run"), "shared texts come from Core, not the add-on");
        // the screen must not use the panel context's texts: they only know the add-on's bundle (raw "cmd.run" seen in the client)
        String screens = java.nio.file.Files.readString(java.nio.file.Path.of("src/main/java/Vystorm/vystorm_core/screen/menus/MenuScreens.java"));
        assertFalse(screens.contains("ctx.text(") || screens.contains("ctx.component("), "MenuScreens resolves texts through MenuTexts");
    }

    private static YamlConfiguration bundle(String language) {
        return YamlConfiguration.loadConfiguration(new InputStreamReader(
                MenuBridgeCoreTest.class.getResourceAsStream("/lang/" + language + ".yml"), StandardCharsets.UTF_8));
    }
}
