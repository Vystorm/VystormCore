package Vystorm.vystorm_core.packet.looks;

import static org.junit.jupiter.api.Assertions.*;
import Vystorm.vystorm_core.packet.internal.looks.LookPack;
import Vystorm.vystorm_core.packet.internal.looks.LookPool;
import Vystorm.vystorm_core.packet.internal.looks.LookStore;
import Vystorm.vystorm_core.packet.internal.looks.LooksLayer;
import Vystorm.vystorm_core.packet.internal.looks.ShapeMap;
import Vystorm.vystorm_core.packet.view.ViewerRef;
import Vystorm.vystorm_core.packet.view.WireStates;
import com.google.gson.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ShapedLooksTest {
    @TempDir Path dir;
    final List<String> warnings = new ArrayList<>();

    /** Every stairs state: facing x half x shape x waterlogged (80). */
    static List<String> stairsStates() {
        List<String> out = new ArrayList<>();
        for (String f : List.of("east", "north", "south", "west"))
            for (String h : List.of("bottom", "top"))
                for (String s : List.of("inner_left", "inner_right", "outer_left", "outer_right", "straight"))
                    for (String w : List.of("false", "true")) out.add("facing=" + f + ",half=" + h + ",shape=" + s + ",waterlogged=" + w);
        return out;
    }
    static List<String> slabStates() {
        List<String> out = new ArrayList<>();
        for (String t : List.of("bottom", "double", "top")) for (String w : List.of("false", "true")) out.add("type=" + t + ",waterlogged=" + w);
        return out;
    }
    /** A carrier type whose wire ids start at {@code base}; its real blocks are shown as {@code base + 1000 + i}. */
    static LookPool.Carrier carrier(LookShape shape, String type, List<String> props, int base) {
        Map<String, int[]> states = new TreeMap<>();
        for (int i = 0; i < props.size(); i++) states.put(props.get(i), new int[] {base + i, base + 1000 + i});
        return new LookPool.Carrier(shape, type, states);
    }
    LookPool pool(LookPool.State... singles) {
        var shapes = List.of(
                carrier(LookShape.STAIRS, "minecraft:waxed_cut_copper_stairs", stairsStates(), 100),
                carrier(LookShape.STAIRS, "minecraft:waxed_exposed_cut_copper_stairs", stairsStates(), 200),
                carrier(LookShape.SLAB, "minecraft:petrified_oak_slab", slabStates(), 300));
        return new LookPool(List.of(singles), shapes, new WireStates(new boolean[4000], new boolean[4000]),
                new LookStore(dir.resolve("block-looks.yml")), warnings::add);
    }

    @Test void givenTwoKeys_whenClaimedByShape_thenDisjointCarriersStableAcrossReload() {
        var p = pool();
        var a = p.claimShaped("a:katarak_stairs", LookShape.STAIRS).orElseThrow();
        var b = p.claimShaped("b:other_stairs", LookShape.STAIRS).orElseThrow();
        assertNotEquals(a.type(), b.type());
        assertEquals(0, p.free(LookShape.STAIRS));
        assertTrue(p.claimShaped("c:third", LookShape.STAIRS).isEmpty());
        assertTrue(warnings.getFirst().contains("STAIRS"));
        var reload = pool();
        assertEquals(b.type(), reload.claimShaped("b:other_stairs", LookShape.STAIRS).orElseThrow().type());
        assertEquals(a.type(), reload.claimShaped("a:katarak_stairs", LookShape.STAIRS).orElseThrow().type());
        assertTrue(reload.claimShaped("a:katarak_stairs", LookShape.SLAB).isEmpty(), "a key keeps its shape");
        assertEquals("minecraft:petrified_oak_slab", reload.claimShaped("a:katarak_slab", LookShape.SLAB).orElseThrow().type());
    }

    @Test void givenSingleStateClaims_thenCarrierTypesStayFreeAndReservedTypesAreSkipped() {
        String copperDefault = "minecraft:waxed_cut_copper_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]";
        var singles = new LookPool.State[] {
                new LookPool.State(LookFamily.WAXED_COPPER, copperDefault, 1, 2),
                new LookPool.State(LookFamily.WAXED_COPPER, "minecraft:waxed_copper_block", 3, 4)};
        var p = pool(singles);
        assertEquals(1, p.free(LookFamily.WAXED_COPPER));
        assertEquals("minecraft:waxed_copper_block", p.claim("a:one", LookFamily.WAXED_COPPER).orElseThrow().blockState());
        assertTrue(p.claim("a:two", LookFamily.WAXED_COPPER).isEmpty(), "single claims never take a shape carrier type");
    }

    @Test void givenStairs_whenMapped_thenEveryOrientationKeepsItsPropertiesAndFallbackPerViewer() {
        var carrier = carrier(LookShape.STAIRS, "minecraft:waxed_cut_copper_stairs", stairsStates(), 100);
        Map<Integer, String> real = new HashMap<>();
        Map<String, Integer> granite = new HashMap<>();
        List<String> props = stairsStates();
        for (int i = 0; i < props.size(); i++) { real.put(2000 + i, props.get(i)); granite.put(props.get(i), 3000 + i); }
        var map = ShapeMap.of(real, carrier.states(), null);
        for (int i = 0; i < props.size(); i++) {
            assertEquals(carrier.states().get(props.get(i))[0], map.shown(2000 + i, true), props.get(i));
            assertEquals(-1, map.shown(2000 + i, false), "no fallback: the real block");
        }
        assertEquals(-1, map.shown(5, true), "other blocks are never shown with the look");
        var withGranite = map.withFallback(real, granite);
        for (int i = 0; i < props.size(); i++) assertEquals(3000 + i, withGranite.shown(2000 + i, false));
        assertEquals(map.shown(2001, true), withGranite.shown(2001, true));
        assertThrows(IllegalArgumentException.class, () -> ShapeMap.of(Map.of(1, "type=bottom,waterlogged=false"), carrier.states(), null));
        assertEquals("minecraft:waxed_cut_copper_stairs[facing=east,half=top,shape=straight,waterlogged=false]",
                ShapedLook.shownState("minecraft:waxed_cut_copper_stairs", "minecraft:stone_stairs[facing=east,half=top,shape=straight,waterlogged=false]"));
    }

    @Test void givenLayer_whenViewerHasNoPack_thenFallbackOrRealElseCustom() {
        BlockLook full = new BlockLook("a:katarak", LookFamily.STONE, 7, "minecraft:infested_stone");
        var carrier = carrier(LookShape.SLAB, "minecraft:petrified_oak_slab", slabStates(), 300);
        BlockLook slab = new BlockLook("a:katarak_slab", null, 300, "minecraft:petrified_oak_slab");
        Map<Integer, String> real = new HashMap<>();
        List<String> props = slabStates();
        for (int i = 0; i < props.size(); i++) real.put(50 + i, props.get(i));
        Map<String, Integer> granite = new HashMap<>();
        for (int i = 0; i < props.size(); i++) granite.put(props.get(i), 60 + i);
        int[] fallback = java.util.stream.IntStream.range(0, 4000).toArray();
        LookSource source = new LookSource() {
            public short[] section(UUID w, int x, int y, int z) { short[] c = new short[4096]; c[0] = 1; c[1] = 2; c[2] = 1; return c; }
            public BlockLook byIndex(int i) { return i == 1 ? full : slab; }
        };
        UUID withPack = UUID.randomUUID(), without = UUID.randomUUID();
        var layer = new LooksLayer(Map.of(), fallback, List.of());
        layer.update(Map.of(full.key(), full, slab.key(), slab), fallback, List.of(source),
                Map.of(full.key(), new LooksLayer.Resolved(9, null),
                        slab.key(), new LooksLayer.Resolved(-1, ShapeMap.of(real, carrier.states(), granite))),
                withPack::equals);
        var p = new ViewerRef(withPack, "p", 0);
        var n = new ViewerRef(without, "n", 1);
        UUID world = UUID.randomUUID();
        // full look: real stone (1) -> custom 7 with pack, configured granite 9 without
        assertEquals(7, layer.replace(p, world, 0, 0, 0, 1));
        assertEquals(9, layer.replace(n, world, 0, 0, 0, 1));
        assertEquals(7, layer.replace(null, world, 0, 0, 0, 1), "Core's own checks count as pack");
        // slab: a real top slab (type=top,waterlogged=false is index 4) -> carrier top slab / granite top slab
        assertEquals(304, layer.replace(p, world, 1, 0, 0, 54));
        assertEquals(64, layer.replace(n, world, 1, 0, 0, 54));
        // a marked slab cell whose real block is something else stays as it is
        assertEquals(1, layer.replace(p, world, 1, 0, 0, 1));
    }

    @Test void givenShapedLooks_whenPackBuilt_thenBlockstatesCoverEveryStateWithOwnModels() {
        var files = LookPack.shapedFiles(List.of(
                new LookPack.Shaped("minecraft:waxed_cut_copper_stairs", LookShape.STAIRS, LookPack.modelFolder("a:katarak/stairs"), "a:block/k", "a:block/k", "a:block/k"),
                new LookPack.Shaped("minecraft:petrified_oak_slab", LookShape.SLAB, LookPack.modelFolder("a:katarak/slab"), "a:block/s", "a:block/t", "a:block/b"),
                new LookPack.Shaped("minecraft:end_stone_brick_wall", LookShape.WALL, LookPack.modelFolder("a:katarak/wall"), "a:block/k", "a:block/k", "a:block/k")));
        var stairs = json(files.get("assets/minecraft/blockstates/waxed_cut_copper_stairs.json")).getAsJsonObject("variants");
        assertEquals(40, stairs.size());
        var outerTop = stairs.getAsJsonObject("facing=east,half=top,shape=outer_right");
        assertEquals("vystorm_looks:block/a/katarak/stairs/outer", outerTop.get("model").getAsString());
        assertEquals(180, outerTop.get("x").getAsInt());
        assertEquals(90, outerTop.get("y").getAsInt());
        var slab = json(files.get("assets/minecraft/blockstates/petrified_oak_slab.json")).getAsJsonObject("variants");
        assertEquals("vystorm_looks:block/a/katarak/slab/top", slab.getAsJsonObject("type=top").get("model").getAsString());
        assertEquals("vystorm_looks:block/a/katarak/slab/double", slab.getAsJsonObject("type=double").get("model").getAsString());
        var wall = json(files.get("assets/minecraft/blockstates/end_stone_brick_wall.json")).getAsJsonArray("multipart");
        assertEquals(9, wall.size());
        for (JsonElement part : wall) assertTrue(part.getAsJsonObject().getAsJsonObject("apply").get("model").getAsString().startsWith("vystorm_looks:block/a/katarak/wall/"));
        var top = json(files.get("assets/vystorm_looks/models/block/a/katarak/slab/top.json"));
        assertEquals("minecraft:block/slab_top", top.get("parent").getAsString());
        assertEquals("a:block/t", top.getAsJsonObject("textures").get("top").getAsString());
        assertEquals("minecraft:block/template_wall_side_tall",
                json(files.get("assets/vystorm_looks/models/block/a/katarak/wall/side_tall.json")).get("parent").getAsString());
        assertEquals("minecraft:block/outer_stairs",
                json(files.get("assets/vystorm_looks/models/block/a/katarak/stairs/outer.json")).get("parent").getAsString());
    }

    @Test void stoneFamilySoundsLikeStoneAndShowsRealInfestedAsPlain() {
        assertEquals("stone", LookFamily.STONE.sound());
        assertEquals("wood", LookFamily.NOTE_BLOCK.sound());
    }

    static JsonObject json(byte[] b) { return JsonParser.parseString(new String(b, StandardCharsets.UTF_8)).getAsJsonObject(); }
}
