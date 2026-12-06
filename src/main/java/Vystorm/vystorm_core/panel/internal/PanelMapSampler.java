package Vystorm.vystorm_core.panel.internal;

import Vystorm.vystorm_core.screen.MapColors;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import org.bukkit.HeightMap;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;

/**
 * The server side of the situation map's terrain (0.76.0): one loaded chunk read top-down, the {@code WORLD_SURFACE}
 * height and the top block's map colour per column, like a vanilla map. Checks {@code isChunkLoaded} first and never
 * loads a chunk. {@code BlockData.getMapColor()} where the server has it, otherwise a small material table (servers
 * without that method). Server thread only. Core-internal.
 */
final class PanelMapSampler implements PanelMapTerrain.Sampler {
    private final Function<String, World> worlds;
    private final Map<Integer, Byte> bases = new HashMap<>();
    private boolean mapColourMissing;

    PanelMapSampler(Function<String, World> worlds) { this.worlds = worlds; }

    /** Worlds from the running server. */
    static PanelMapSampler server() { return new PanelMapSampler(org.bukkit.Bukkit::getWorld); }

    @Override public PanelMapTerrain.Column sample(String worldName, int cx, int cz) {
        World world = worlds.apply(worldName);
        if (world == null || !world.isChunkLoaded(cx, cz)) return null;
        short[] heights = new short[256];
        byte[] colours = new byte[256];
        int bx = cx << 4, bz = cz << 4;
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                int y = world.getHighestBlockYAt(bx + x, bz + z, HeightMap.WORLD_SURFACE);
                Block top = world.getBlockAt(bx + x, y, bz + z);
                heights[z * 16 + x] = (short) y;
                colours[z * 16 + x] = (byte) base(top);
            }
        }
        return new PanelMapTerrain.Column(heights, colours);
    }

    private int base(Block block) {
        if (!mapColourMissing) {
            try {
                int rgb = block.getBlockData().getMapColor().asRGB();
                return bases.computeIfAbsent(rgb, c -> (byte) ((MapColors.table().nearest(c) & 0xFF) >> 2));
            } catch (NoSuchMethodError | AbstractMethodError older) {
                mapColourMissing = true;
            } catch (RuntimeException failed) {
                return fallbackBase(block.getType());
            }
        }
        return fallbackBase(block.getType());
    }

    /** Base map colour of a material without {@code getMapColor} (rough, by name). */
    static int fallbackBase(Material type) {
        String n = type == null ? "" : type.name().toLowerCase(Locale.ROOT);
        int rgb;
        if (n.contains("water") || n.equals("kelp") || n.contains("seagrass")) rgb = 0x4040FF;
        else if (n.contains("lava")) rgb = 0xFF0000;
        else if (n.contains("leaves")) rgb = 0x007C00;
        else if (n.equals("grass_block") || n.contains("grass") || n.contains("fern")) rgb = 0x7FB238;
        else if (n.contains("sand")) rgb = 0xF7E9A3;
        else if (n.contains("snow") || n.contains("powder")) rgb = 0xFFFFFF;
        else if (n.contains("ice")) rgb = 0xA0A0FF;
        else if (n.contains("dirt") || n.contains("mud") || n.contains("farmland") || n.contains("path")) rgb = 0x976D4D;
        else if (n.contains("log") || n.contains("plank") || n.contains("wood")) rgb = 0x8F7748;
        else if (n.contains("netherrack") || n.contains("nether")) rgb = 0x700200;
        else rgb = 0x707070;
        return (MapColors.table().nearest(rgb) & 0xFF) >> 2;
    }
}
