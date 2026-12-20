package Vystorm.vystorm_core._uiMethods.settings;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.PanelSession;
import Vystorm.vystorm_core.panel.PanelTesting;
import com.google.gson.JsonObject;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

/** The feature panel (0.74.0): row model (filter, chips, chosen row) and a full render through the panel schema. */
class FeaturePanelTest {
    static final String DEFAULTS = """
            trains:
              enabled: true
            travel-gates:
              enabled: true
              energy:
                enabled: false
            auto-protect: true
            """;

    @TempDir Path dir;
    private MockedStatic<org.bukkit.Bukkit> bukkit;

    @BeforeEach void up() { bukkit = mockStatic(org.bukkit.Bukkit.class); bukkit.when(org.bukkit.Bukkit::isPrimaryThread).thenReturn(true); }
    @AfterEach void down() { bukkit.close(); }

    private ConfigEditorService service() throws Exception {
        Plugin owner = mock(Plugin.class);
        when(owner.getName()).thenReturn("Example");
        when(owner.getDataFolder()).thenReturn(dir.toFile());
        when(owner.getDescription()).thenReturn(new org.bukkit.plugin.PluginDescriptionFile("Example", "1.0", "example.Main"));
        when(owner.getLogger()).thenReturn(Logger.getLogger("t"));
        when(owner.isEnabled()).thenReturn(true);
        when(owner.getResource(any())).thenAnswer(i -> "config.yml".equals(i.getArgument(0)) ? new ByteArrayInputStream(DEFAULTS.getBytes(StandardCharsets.UTF_8)) : null);
        YamlConfiguration live = new YamlConfiguration();
        live.loadFromString(DEFAULTS.replace("auto-protect: true", "auto-protect: false"));
        when(owner.getConfig()).thenReturn(live);
        Files.writeString(dir.resolve("config.yml"), DEFAULTS.replace("auto-protect: true", "auto-protect: false"));
        var registry = new SettingsRegistry(mock(Plugin.class), () -> null, p -> {});
        var service = new ConfigEditorService(() -> mock(Plugin.class), () -> registry, () -> null, new ConfigEditorService.Permissions() {
            @Override public void add(String node, String description, String parent) {}
            @Override public void remove(String node, String parent) {}
        });
        service.register(owner, "config.yml", () -> {});
        service.activation(owner, "travel-gates.energy.enabled", SettingPolicy.Activation.RESTART);
        return service;
    }

    private static Player admin() {
        Player p = mock(Player.class);
        when(p.getName()).thenReturn("admin");
        when(p.hasPermission(any(String.class))).thenReturn(true);
        return p;
    }

    static final Function<FeaturePanel.Entry, String> PATH = e -> e.feature().path();

    @Test
    void givenFeatures_whenFiltered_thenPluginSearchAndOffOnlyNarrowTheListInFileOrder() throws Exception {
        List<FeaturePanel.Entry> all = FeaturePanel.entries(service(), admin());
        assertEquals(List.of("trains.enabled", "travel-gates.enabled", "travel-gates.energy.enabled", "auto-protect"), all.stream().map(e -> e.feature().path()).toList());
        assertEquals(4, FeaturePanel.filter(all, new FeaturePanel.Filter("", "", false), PATH, e -> "").size());
        assertEquals(0, FeaturePanel.filter(all, new FeaturePanel.Filter("Other", "", false), PATH, e -> "").size());
        assertEquals(List.of("travel-gates.enabled", "travel-gates.energy.enabled"),
                FeaturePanel.filter(all, new FeaturePanel.Filter("example", "gates", false), PATH, e -> "").stream().map(e -> e.feature().path()).toList());
        assertEquals(List.of("travel-gates.energy.enabled", "auto-protect"),
                FeaturePanel.filter(all, new FeaturePanel.Filter("", "", true), PATH, e -> "").stream().map(e -> e.feature().path()).toList());
        assertEquals(1, FeaturePanel.filter(all, new FeaturePanel.Filter("", "cost energy", false), PATH, e -> e.feature().path().contains("energy") ? "Gates cost energy" : "").size(),
                "the description is searched too");
    }

    @Test
    void givenStates_whenChipsAreBuilt_thenOffChangedAndRestartInThatOrder() throws Exception {
        List<FeaturePanel.Entry> all = FeaturePanel.entries(service(), admin());
        Map<String, List<String>> chips = new HashMap<>();
        for (FeaturePanel.Entry e : all) chips.put(e.feature().path(), FeaturePanel.chips(e));
        assertEquals(List.of(), chips.get("trains.enabled"));
        assertEquals(List.of("off", "restart"), chips.get("travel-gates.energy.enabled"), "off by default, applies after a restart");
        assertEquals(List.of("off", "changed"), chips.get("auto-protect"), "switched off against its default");
        assertEquals(all.get(2), FeaturePanel.selected(all, all.get(2).key()));
        assertEquals(all.getFirst(), FeaturePanel.selected(all, "gone"), "a key no longer listed falls back to the first row");
        assertNull(FeaturePanel.selected(List.of(), null));
    }

    @Test
    void givenThePanel_whenRendered_thenTheSchemaAcceptsItAndRowsCarryTheirSwitches() throws Exception {
        ConfigEditorService service = service();
        Player p = admin();
        Map<String, Object> store = new HashMap<>();
        PanelSession session = new PanelSession() {
            @Override public int id() { return 1; }
            @SuppressWarnings("unchecked") @Override public <T> T get(String key) { return (T) store.get(key); }
            @Override public void put(String key, Object value) { store.put(key, value); }
            @Override public void remove(String key) { store.remove(key); }
        };
        PanelContext ctx = new PanelContext() {
            @Override public Player player() { return p; }
            @Override public String arg() { return ""; }
            @Override public String text(String key, Object... placeholders) { return key; }
            @Override public Component component(String key, Object... placeholders) { return Component.text(key); }
            @Override public PanelSession session() { return session; }
        };
        store.put("selected", "Example:config.yml:auto-protect");
        Panel panel = FeaturePanel.render(ctx, service);
        JsonObject doc = PanelTesting.render("vystorm_core:features", panel, p);
        for (int i = 0; i < 4; i++) assertNotNull(PanelTesting.find(doc, "on-" + i), "switch of row " + i);
        assertEquals("switch", PanelTesting.find(doc, "on-0").get("look").getAsString());
        assertEquals("row-selected", PanelTesting.find(doc, "row-3").get("look").getAsString(), "the chosen feature is outlined");
        assertNotNull(PanelTesting.find(doc, "editor"), "the config editor stays one click away");
        assertTrue(doc.getAsJsonObject("root").has("footerNote"));
    }

    @Test
    void givenOnePluginChosen_whenRendered_thenOnlyItsChipStaysAndItsClickBringsTheChipsBack() throws Exception {
        ConfigEditorService service = service();
        Player p = admin();
        Map<String, Object> store = new HashMap<>();
        PanelSession session = new PanelSession() {
            @Override public int id() { return 1; }
            @SuppressWarnings("unchecked") @Override public <T> T get(String key) { return (T) store.get(key); }
            @Override public void put(String key, Object value) { store.put(key, value); }
            @Override public void remove(String key) { store.remove(key); }
        };
        PanelContext ctx = new PanelContext() {
            @Override public Player player() { return p; }
            @Override public String arg() { return "Example"; }
            @Override public String text(String key, Object... placeholders) { return key; }
            @Override public Component component(String key, Object... placeholders) { return Component.text(key); }
            @Override public PanelSession session() { return session; }
        };
        JsonObject folded = PanelTesting.render("vystorm_core:features", FeaturePanel.render(ctx, service), p);
        assertNotNull(PanelTesting.find(folded, "plugin-chosen"), "the chosen plugin as one chip");
        assertNull(PanelTesting.find(folded, "plugin"), "the other chips are gone");
        store.put("chips", true);   // what a click on the chosen chip stores
        JsonObject open = PanelTesting.render("vystorm_core:features", FeaturePanel.render(ctx, service), p);
        assertNotNull(PanelTesting.find(open, "plugin"), "every chip is back");
        assertNull(PanelTesting.find(open, "plugin-chosen"));
    }

    @Test
    void givenProfiles_whenTheChipsAreFolded_thenTheListGetsTheFreedRoom() {
        assertTrue(FeaturePanel.folded(0, null));
        assertFalse(FeaturePanel.folded(0, true), "chips opened again");
        assertFalse(FeaturePanel.folded(-1, null), "All: the chips stay");
        int normal = FeaturePanel.foldedListPx(Vystorm.vystorm_core.screen.ScreenProfile.DEFAULT);
        assertTrue(normal >= 170, "clearly more than the old 128 px at the default size: " + normal);
        int big = FeaturePanel.foldedListPx(new Vystorm.vystorm_core.screen.ScreenProfile(16.0 / 9, 70, 1.6));
        assertTrue(big >= 80 && big < normal, "the largest Size keeps a smaller list that still fits: " + big);
    }
}
