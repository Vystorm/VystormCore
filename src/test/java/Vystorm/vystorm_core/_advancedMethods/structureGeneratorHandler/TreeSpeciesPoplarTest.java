package Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.*;
import org.bukkit.Material;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** Poplar (Minecraft 26.3) is resolved by name: absent without error on older APIs, complete on 26.3. */
class TreeSpeciesPoplarTest {
    private static final String SPECIES = TreeSpecies.class.getName();

    @Test void givenTestApiWithoutPoplarThenPoplarIsUnavailableAndNeverFoundByMaterial() {
        // The test classpath is Paper API 1.21.11: pale oak exists, poplar does not.
        assertTrue(TreeSpecies.PALE_OAK.available());
        assertFalse(TreeSpecies.POPLAR.available());
        assertEquals(List.of(Material.OAK_LEAVES), TreeSpecies.POPLAR.leafVariants());
        assertEquals(Material.OAK_LEAVES, TreeSpecies.POPLAR.pickLeaves(new Random(1)));
        assertEquals(TreeSpecies.OAK, TreeSpecies.fromSapling(Material.OAK_SAPLING));
        assertEquals(TreeSpecies.OAK, TreeSpecies.fromLog(Material.OAK_LOG));
        assertEquals(TreeSpecies.OAK, TreeSpecies.fromLeaves(Material.OAK_LEAVES));
        assertEquals(TreeSpecies.PALE_OAK, TreeSpecies.fromLeaves(Material.PALE_OAK_LEAVES));
        assertFalse(WorldTreePlan.supports(Material.matchMaterial("STONE")));
    }

    @Test void givenSingleColourSpeciesThenPickLeavesKeepsTheRandomStreamUntouched() {
        for (TreeSpecies species : TreeSpecies.values()) {
            if (species.leafVariants().size() != 1) continue;
            Random used = new Random(5), fresh = new Random(5);
            assertEquals(species.leaves, species.pickLeaves(used));
            assertEquals(fresh.nextLong(), used.nextLong(), species.toString());
            assertEquals(species.leaves, species.pickLeaves(99L));
        }
    }

    @Test void givenNewApiShapeThenPoplarResolvesWithThreeWeightedLeafColours() {
        // Stand-ins for a 26.3 material table: every name resolves.
        Map<String, Material> table = Map.of("POPLAR_SAPLING", Material.BIRCH_SAPLING, "POPLAR_LOG", Material.BIRCH_LOG,
                "ORANGE_POPLAR_LEAVES", Material.ACACIA_LEAVES, "RED_POPLAR_LEAVES", Material.CHERRY_LEAVES,
                "YELLOW_POPLAR_LEAVES", Material.BIRCH_LEAVES);
        var resolved = TreeSpecies.Resolved.of("POPLAR_SAPLING", "POPLAR_LOG",
                new String[]{"ORANGE_POPLAR_LEAVES", "RED_POPLAR_LEAVES", "YELLOW_POPLAR_LEAVES"}, new int[]{240, 200, 90}, table::get);
        assertTrue(resolved.available());
        assertEquals(List.of(Material.ACACIA_LEAVES, Material.CHERRY_LEAVES, Material.BIRCH_LEAVES), resolved.leaves());
        // One missing name: nothing of the species is used.
        var partial = TreeSpecies.Resolved.of("POPLAR_SAPLING", "POPLAR_LOG", new String[]{"ORANGE_POPLAR_LEAVES", "GONE"},
                new int[]{1, 1}, table::get);
        assertFalse(partial.available());
        assertEquals(Material.OAK_SAPLING, partial.sapling());
    }

    @Test void givenPaper1206ApiWhenSpeciesLoadThenPoplarAndPaleOakAreUnavailableWithoutError() throws Exception {
        List<URL> urls = new ArrayList<>();
        urls.add(location());
        for (String path : test.TestClasspath.property("vystorm.test.baselineClasspath").split(File.pathSeparator))
            urls.add(Path.of(path).toUri().toURL());
        try (URLClassLoader loader = new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader())) {
            Map<String, Object[]> species = describe(loader);
            assertEquals(10, species.size());
            assertEquals(false, species.get("POPLAR")[0]);
            assertEquals(false, species.get("PALE_OAK")[0]);
            assertEquals(true, species.get("OAK")[0]);
            assertEquals("OAK_SAPLING", species.get("POPLAR")[1]);
            assertEquals("[OAK_LEAVES]", species.get("POPLAR")[2]);
        }
    }

    @Test void givenSpigot262ApiWhenSpeciesLoadThenOnlyPoplarIsUnavailable() throws Exception {
        List<URL> urls = new ArrayList<>();
        urls.add(location());
        for (String path : test.TestClasspath.property("vystorm.test.spigotClasspath").split(File.pathSeparator)) urls.add(Path.of(path).toUri().toURL());
        for (String path : test.TestClasspath.property("vystorm.test.classpath").split(File.pathSeparator))
            if (!Path.of(path).getFileName().toString().startsWith("paper-api-")) urls.add(Path.of(path).toUri().toURL());
        try (URLClassLoader loader = new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader())) {
            Map<String, Object[]> species = describe(loader);
            assertEquals(false, species.get("POPLAR")[0]);
            assertEquals(true, species.get("PALE_OAK")[0]);
            assertEquals("PALE_OAK_LEAVES", species.get("PALE_OAK")[3]);
        }
    }

    /** Runs only with {@code -Ppaper263ApiJar=<Paper or Purpur API 26.3 jar>} (not in the repository). */
    @Test void givenApi263WhenSpeciesLoadThenPoplarIsCompleteWithThreeLeafColours() throws Exception {
        String jar = System.getProperty("vystorm.test.paper263Api", "");
        Assumptions.assumeFalse(jar.isBlank(), "no 26.3 API jar given");
        List<URL> urls = new ArrayList<>();
        urls.add(location());
        urls.add(Path.of(jar).toUri().toURL());
        for (String path : test.TestClasspath.property("vystorm.test.classpath").split(File.pathSeparator))
            if (!Path.of(path).getFileName().toString().startsWith("paper-api-")) urls.add(Path.of(path).toUri().toURL());
        try (URLClassLoader loader = new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader())) {
            Map<String, Object[]> species = describe(loader);
            assertEquals(true, species.get("POPLAR")[0]);
            assertEquals("POPLAR_SAPLING", species.get("POPLAR")[1]);
            assertEquals("[ORANGE_POPLAR_LEAVES, RED_POPLAR_LEAVES, YELLOW_POPLAR_LEAVES]", species.get("POPLAR")[2]);
            assertEquals("ORANGE_POPLAR_LEAVES", species.get("POPLAR")[3]);
            Class<?> type = loader.loadClass(SPECIES), material = loader.loadClass("org.bukkit.Material");
            Object sapling = material.getMethod("valueOf", String.class).invoke(null, "POPLAR_SAPLING");
            Object poplar = type.getMethod("fromSapling", material).invoke(null, sapling);
            assertEquals("POPLAR", String.valueOf(poplar));
            Object red = material.getMethod("valueOf", String.class).invoke(null, "RED_POPLAR_LEAVES");
            assertEquals(true, type.getMethod("isLeaves", material).invoke(null, red));
            assertEquals(poplar, type.getMethod("fromLeaves", material).invoke(null, red));
            // Leaf colour per seed covers all three colours.
            Set<String> colours = new TreeSet<>();
            for (long seed = 0; seed < 64; seed++) colours.add(String.valueOf(type.getMethod("pickLeaves", long.class).invoke(poplar, seed)));
            assertEquals(Set.of("ORANGE_POPLAR_LEAVES", "RED_POPLAR_LEAVES", "YELLOW_POPLAR_LEAVES"), colours);
            // The world tree plan grows poplar on this API.
            Class<?> plan = loader.loadClass(WorldTreePlan.class.getName()), pos = loader.loadClass(StructurePos.class.getName());
            Object origin = pos.getConstructor(int.class, int.class, int.class).newInstance(0, 0, 0);
            Map<?, ?> blocks = (Map<?, ?>) plan.getMethod("generate", material, pos, long.class, int.class, int.class)
                    .invoke(null, sapling, origin, 3L, 160, 44);
            Set<String> kinds = new TreeSet<>();
            for (Object m : blocks.values()) kinds.add(String.valueOf(m));
            assertTrue(kinds.contains("POPLAR_LOG") && kinds.contains("POPLAR_WOOD"), kinds.toString());
            assertTrue(kinds.stream().anyMatch(k -> k.endsWith("_POPLAR_LEAVES")), kinds.toString());
            assertTrue(kinds.stream().noneMatch(k -> k.startsWith("OAK_")), kinds.toString());
        }
    }

    @Test void givenPoplarWorldTreeThenItIsTallNarrowAndUnclipped() {
        for (int[] size : new int[][]{{32, 12}, {96, 24}, {160, 44}, {192, 48}}) for (long seed : List.of(0L, 3L, 42L)) {
            String label = Arrays.toString(size) + " seed " + seed;
            GiantTree tree = new GiantTree(TreeSpecies.POPLAR, seed, size[0], size[1]).build();
            assertEquals(0, tree.clipped, label);
            Map<StructurePos, Material> plan = tree.toMap(new StructurePos(0, 0, 0), WorldTreePlan.MAX_BLOCKS);
            double reach = 0; int top = 0, lowestLeaf = Integer.MAX_VALUE;
            for (var e : plan.entrySet()) {
                var p = e.getKey();
                if (e.getValue() != TreeSpecies.POPLAR.leaves) continue; // the test API resolves poplar to oak leaves
                reach = Math.max(reach, Math.hypot(p.x() - 5, p.z() - 5));
                top = Math.max(top, p.y()); lowestLeaf = Math.min(lowestLeaf, p.y());
            }
            // Columnar: the crown stays within about half the asked radius but runs almost the whole height.
            assertTrue(reach <= size[1] * .62 + 6, label + " crown reach " + reach);
            assertTrue(top >= size[0] - 6, label + " top " + top);
            assertTrue(lowestLeaf <= size[0] * .30, label + " lowest leaf " + lowestLeaf);
        }
    }

    private static URL location() { return TreeSpecies.class.getProtectionDomain().getCodeSource().getLocation(); }

    /** name -> {available, sapling, leafVariants, leaves}, read through the isolated loader. */
    private static Map<String, Object[]> describe(ClassLoader loader) throws Exception {
        Class<?> type = loader.loadClass(SPECIES);
        Map<String, Object[]> out = new LinkedHashMap<>();
        for (Object constant : type.getEnumConstants())
            out.put(String.valueOf(constant), new Object[]{type.getMethod("available").invoke(constant),
                    String.valueOf(type.getField("sapling").get(constant)), String.valueOf(type.getMethod("leafVariants").invoke(constant)),
                    String.valueOf(type.getField("leaves").get(constant))});
        return out;
    }
}
