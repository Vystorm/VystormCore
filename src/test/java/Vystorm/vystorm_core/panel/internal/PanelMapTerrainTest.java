package Vystorm.vystorm_core.panel.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.screen.MapColors;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.bukkit.Color;
import org.bukkit.HeightMap;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.junit.jupiter.api.Test;

/** Terrain cache of situation maps (0.76.0): no chunk loads, sampling spread over ticks, nearest chunks first, expiry. */
class PanelMapTerrainTest {
    static final int GRASS = (MapColors.table().nearest(0x7FB238) & 0xFF) >> 2;

    /** A fake world: chunks with cx in [-1, 1] and cz in [-1, 1] are loaded, height = 60 + cx; every sample is recorded. */
    static final class FakeSampler implements PanelMapTerrain.Sampler {
        final List<String> sampled = new ArrayList<>();
        @Override public PanelMapTerrain.Column sample(String world, int cx, int cz) {
            sampled.add(cx + "," + cz);
            if (Math.abs(cx) > 1 || Math.abs(cz) > 1) return null;
            short[] h = new short[256];
            byte[] b = new byte[256];
            java.util.Arrays.fill(h, (short) (60 + cx));
            java.util.Arrays.fill(b, (byte) GRASS);
            return new PanelMapTerrain.Column(h, b);
        }
    }

    static PanelMapSpec spec() { return new PanelMapSpec("world", 0, 0, 1, true, null, false, 1, 1, List.of()); }

    @Test
    void givenNothingSampled_whenAsked_thenUnknownAndNothingIsSampledUntilATick() {
        FakeSampler s = new FakeSampler();
        PanelMapTerrain t = new PanelMapTerrain(s, () -> 0L, 4096);
        assertEquals(PanelMapTerrain.UNKNOWN, t.at("world", 5, 5));
        t.wantAround(spec(), 128, 127);
        assertTrue(s.sampled.isEmpty(), "asking never samples on the spot");
        assertEquals(4, t.tick(4));
        assertEquals(List.of("0,0", "-1,0", "0,-1", "1,0").size(), s.sampled.size());
        assertEquals("0,0", s.sampled.getFirst(), "the centre chunk first");
        assertEquals(1, t.generation());
    }

    @Test
    void givenBudget_whenTicked_thenAtMostThatManyChunksPerTickUntilTheViewIsDone() {
        FakeSampler s = new FakeSampler();
        PanelMapTerrain t = new PanelMapTerrain(s, () -> 0L, 4096);
        t.wantAround(spec(), 128, 127);   // 128 blocks: chunks -4..3 = 8 x 8
        int ticks = 0;
        while (t.tick(12) > 0) ticks++;
        assertEquals(64, s.sampled.size());
        assertEquals(6, ticks, "64 chunks at 12 per tick");
        assertEquals(PanelMapTerrain.pack(61, GRASS), t.at("world", 20, 3), "chunk 1,0: height 61");
        assertEquals(PanelMapTerrain.UNKNOWN, t.at("world", 40, 3), "chunk 2,0 is not loaded: unknown (dark)");
        t.wantAround(spec(), 128, 127);
        assertEquals(0, t.tick(12), "fresh columns and fresh 'not loaded' answers are not asked again");
    }

    @Test
    void givenTime_whenColumnsGetOld_thenAskedAgainButTheOldPixelsStayMeanwhile() {
        FakeSampler s = new FakeSampler();
        AtomicLong now = new AtomicLong();
        PanelMapTerrain t = new PanelMapTerrain(s, now::get, 4096);
        t.wantAround(spec(), 16, 16);
        while (t.tick(100) > 0) { }
        int first = s.sampled.size();
        now.set(PanelMapTerrain.UNLOADED_RETRY_MS + 1);
        t.wantAround(spec(), 16, 16);
        assertEquals(0, t.tick(100), "loaded columns are still fresh");
        now.set(PanelMapTerrain.FRESH_MS + 1);
        t.wantAround(spec(), 16, 16);
        assertTrue(t.tick(100) > 0);
        assertTrue(s.sampled.size() > first);
        assertNotEquals(PanelMapTerrain.UNKNOWN, t.at("world", 0, 0));
    }

    @Test
    void givenCap_whenMoreColumnsArrive_thenTheOldestGoFirst() {
        FakeSampler s = new FakeSampler();
        PanelMapTerrain t = new PanelMapTerrain(s, () -> 0L, 2);
        t.want("world", 0, 0);
        t.want("world", 1, 0);
        t.want("world", 0, 1);
        t.tick(3);
        assertEquals(PanelMapTerrain.UNKNOWN, t.at("world", 0, 0), "evicted");
        assertNotEquals(PanelMapTerrain.UNKNOWN, t.at("world", 0, 16), "chunk 0,1 stays");
    }

    @Test
    void givenFakeWorld_whenTheBukkitSamplerReadsAChunk_thenTopHeightsAndMapColoursWithoutLoadingAnything() {
        World world = mock(World.class);
        when(world.isChunkLoaded(0, 0)).thenReturn(true);
        when(world.isChunkLoaded(1, 0)).thenReturn(false);
        when(world.getHighestBlockYAt(anyInt(), anyInt(), eq(HeightMap.WORLD_SURFACE))).thenAnswer(a -> (int) a.getArgument(0) == 3 ? 70 : 64);
        Block grass = mock(Block.class);
        BlockData data = mock(BlockData.class);
        when(data.getMapColor()).thenReturn(Color.fromRGB(0x7FB238));
        when(grass.getBlockData()).thenReturn(data);
        when(grass.getType()).thenReturn(Material.GRASS_BLOCK);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenReturn(grass);
        PanelMapSampler sampler = new PanelMapSampler(name -> "world".equals(name) ? world : null);

        PanelMapTerrain.Column c = sampler.sample("world", 0, 0);
        assertNotNull(c);
        assertEquals(64, c.heights()[0]);
        assertEquals(70, c.heights()[3], "column x 3");
        assertEquals(GRASS, c.bases()[0]);
        assertNull(sampler.sample("world", 1, 0), "not loaded: no sample");
        assertNull(sampler.sample("nether", 0, 0), "unknown world: no sample");
        verify(world, never()).getChunkAt(anyInt(), anyInt());
        verify(world, never()).loadChunk(anyInt(), anyInt());
    }

    @Test
    void givenNoMapColourMethod_whenSampled_thenAMaterialTableGivesTheColour() {
        assertEquals((MapColors.table().nearest(0x4040FF) & 0xFF) >> 2, PanelMapSampler.fallbackBase(Material.WATER));
        assertEquals((MapColors.table().nearest(0x7FB238) & 0xFF) >> 2, PanelMapSampler.fallbackBase(Material.GRASS_BLOCK));
        assertTrue(PanelMapSampler.fallbackBase(Material.STONE) > 0);
    }
}
