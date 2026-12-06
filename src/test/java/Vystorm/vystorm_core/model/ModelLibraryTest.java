package Vystorm.vystorm_core.model;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.pack.AssetRegistry;
import Vystorm.vystorm_core.pack.internal.ContentAssets;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModelLibraryTest {
    final AssetRegistry registry = new AssetRegistry();
    final Plugin core = plugin("vystorm_core"), bloodMoon = plugin("BloodMoon");

    static Plugin plugin(String name) { Plugin p = mock(Plugin.class); when(p.getName()).thenReturn(name); return p; }

    ModelLibrary library() { return new ModelLibrary(new ContentAssets(registry::register)); }

    static InputStreamReader golem() {
        return new InputStreamReader(Objects.requireNonNull(ModelLibraryTest.class.getResourceAsStream("/models/test_golem.bbmodel")), StandardCharsets.UTF_8);
    }

    @Test void givenOwnNamespace_whenLoaded_thenPackModuleAndSourceKept() throws Exception {
        ModelLibrary library = library();
        library.load(bloodMoon, "bloodmoon:golem", golem());
        assertTrue(library.ids().contains("bloodmoon:golem"));
        assertTrue(registry.hasModule("content-bloodmoon"));
        assertEquals(1, registry.modules().size(), "only the plugin's own module, no override module");
        assertTrue(library.get("bloodmoon:golem").orElseThrow().source().length > 100);
        assertThrows(IllegalArgumentException.class, () -> library.load(plugin("Other"), "bloodmoon:x", golem()));
        library.unregisterAll(bloodMoon);
        assertTrue(library.ids().isEmpty());
    }

    @Test void givenLoadedModel_whenPackFilesListed_thenNoneUnderAssetsMinecraft() throws Exception {
        library().load(bloodMoon, "bloodmoon:golem", golem());
        var paths = registry.modules().stream().flatMap(m -> m.files().keySet().stream()).toList();
        assertFalse(paths.isEmpty());
        assertTrue(paths.stream().allMatch(p -> p.startsWith("assets/bloodmoon/")), paths.toString());
        assertTrue(paths.stream().noneMatch(p -> p.startsWith("assets/minecraft/")), "no vanilla overrides (paper.json)");
    }

    @Test void givenFolder_whenLoaded_thenIdsFromFileNamesAndBrokenSkipped(@TempDir Path dir) throws Exception {
        try (var in = ModelLibraryTest.class.getResourceAsStream("/models/test_golem.bbmodel")) { Files.copy(Objects.requireNonNull(in), dir.resolve("Stone Golem.bbmodel")); }
        Files.writeString(dir.resolve("broken.bbmodel"), "{nope");
        Files.writeString(dir.resolve("notes.txt"), "x");
        ModelLibrary library = library();
        assertEquals(1, library.loadFolder(bloodMoon, dir.toFile()));
        assertTrue(library.ids().contains("bloodmoon:stone_golem"));
        assertEquals(0, library.loadFolder(bloodMoon, new File(dir.toFile(), "missing")));
    }
}
