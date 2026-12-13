package Vystorm.vystorm_core.compat;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class PluginLandTest {
    private static byte[] noise(String names) { return names.getBytes(StandardCharsets.ISO_8859_1); }

    @Test void onlyTheServerThatSkipsPluginGeneratorsIsCorrected() {
        assertTrue(PluginLand.skips(noise("CustomChunkGenerator fillFromNoise buildSurface")), "Paper 26.4");
        assertFalse(PluginLand.skips(noise("CustomChunkGenerator shouldGenerateNoise")), "Paper 26.3 asks the plugin");
        assertFalse(PluginLand.skips(noise("fillFromNoise")), "Spigot does not know plugin generators here");
    }

    @Test void nothingIsWrongWithoutThatServer() { assertTrue(PluginLand.works()); }

    @Test void theGeneratorInBetweenLeavesEverythingToTheServer() {
        var between = new PluginLand.Untouched();
        assertTrue(between.shouldGenerateNoise() && between.shouldGenerateSurface() && between.shouldGenerateCaves()
                && between.shouldGenerateDecorations() && between.shouldGenerateMobs() && between.shouldGenerateStructures());
    }
}
