package Vystorm.vystorm_core.screen.menus;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The menu add-on runtime (0.91.0 tests): the one-time takeover of VystormScreensBridge 1.0.0 and the release on disable. */
class MenuAddonsRuntimeTest {
    @TempDir Path dir;
    final YamlConfiguration config = new YamlConfiguration();

    MenuAddonsRuntime runtime() throws Exception {
        JavaPlugin core = mock(JavaPlugin.class);
        when(core.getDataFolder()).thenReturn(dir.resolve("vystorm_core").toFile());
        when(core.getConfig()).thenReturn(config);
        when(core.getLogger()).thenReturn(Logger.getLogger("test-menu-addons"));
        when(core.isEnabled()).thenReturn(true);
        Constructor<MenuAddonsRuntime> c = MenuAddonsRuntime.class.getDeclaredConstructor(JavaPlugin.class, API.class);
        c.setAccessible(true);
        return c.newInstance(core, mock(API.class));
    }

    @AfterEach void clear() throws Exception { setInstance(null); }

    static void setInstance(MenuAddonsRuntime runtime) throws Exception {
        Field f = MenuAddonsRuntime.class.getDeclaredField("instance");
        f.setAccessible(true);
        f.set(null, runtime);
    }

    @Test void givenOldBridgeFiles_whenTakenOver_thenCopiedOnceAndTheOldFilesStay() throws Exception {
        Path old = Files.createDirectories(dir.resolve(Migration.BASE));
        Files.writeString(old.resolve("config.yml"), "always-chest:\n- Shop\nformat-text: false\n");
        Files.writeString(old.resolve("learned.yml"), "storage-menus:\n- shop|holder|Backpack\n");
        MenuAddonsRuntime runtime = runtime();
        runtime.importBase(old.toFile());
        assertEquals(List.of("Shop"), config.getStringList("menu-bridge.always-chest"));
        assertFalse(config.getBoolean("menu-bridge.format-text", true));
        assertTrue(Files.exists(dir.resolve("vystorm_core/menu-bridge/" + MenuAddonsRuntime.IMPORTED)), "marker written");
        assertEquals(List.of("shop|holder|Backpack"), ChestMenus.Memory.read(dir.resolve("vystorm_core/menu-bridge/learned.yml").toFile()));
        assertTrue(Files.exists(old.resolve("config.yml")), "the old files are only read");

        Files.writeString(old.resolve("config.yml"), "always-chest:\n- Other\n");
        config.set("menu-bridge.always-chest", List.of("Mine"));
        runtime.importBase(old.toFile());
        assertEquals(List.of("Mine"), config.getStringList("menu-bridge.always-chest"), "taken over once only");
    }

    @Test void givenNoOldBridge_whenTakenOver_thenNothingChanges() throws Exception {
        MenuAddonsRuntime runtime = runtime();
        runtime.importBase(dir.resolve("missing").toFile());
        assertFalse(config.isSet("menu-bridge"));
        assertFalse(Files.exists(dir.resolve("vystorm_core/menu-bridge/" + MenuAddonsRuntime.IMPORTED)));
    }

    @Test void givenTwoAddons_whenOneIsDisabled_thenOnlyItsRegistrationGoes() throws Exception {
        MenuAddonsRuntime runtime = runtime();
        Plugin shopAddon = EventStageTesting.plugin("VystormMenus-Shop"), worldsAddon = EventStageTesting.plugin("VystormMenus-Worlds");
        @SuppressWarnings("unchecked") Map<String, Object> adapters = (Map<String, Object>) field(runtime, "adapters");
        Class<?> reg = Class.forName(MenuAddonsRuntime.class.getName() + "$AdapterReg");
        Constructor<?> make = reg.getDeclaredConstructors()[0];
        make.setAccessible(true);
        adapters.put("shop", make.newInstance(shopAddon, null, null, null));
        adapters.put("worlds", make.newInstance(worldsAddon, null, null, null));
        setInstance(runtime);
        assertTrue(runtime.covered("Shop"));
        MenuAddonsRuntime.release(shopAddon);
        assertFalse(runtime.covered("Shop"), "a disabled add-on no longer claims its plugin's menus");
        assertTrue(runtime.covered("Worlds"));
        MenuAddonsRuntime.release(null);
        assertTrue(runtime.covered("Worlds"));
    }

    static Object field(Object target, String name) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }
}
