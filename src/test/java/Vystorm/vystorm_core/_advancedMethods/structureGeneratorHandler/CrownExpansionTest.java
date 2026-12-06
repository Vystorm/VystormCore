package Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CrownExpansionTest {
    @Test void scalesBothCrownDimensionsWithoutExtendingOrThickeningTheTrunk() {
        var tree = new Tree(100);
        var original = Map.copyOf(tree.blocks);
        tree.expand(1);
        assertEquals(original, tree.blocks);
        tree.expand(1.35);
        assertEquals(14, tree.radius()); // 10 * 1.35, rounded to blocks
        assertEquals(27, tree.height()); // originally 20 layers
        original.forEach((p, m) -> {
            if (m == Material.OAK_LOG) assertEquals(m, tree.blocks.get(p));
        });
        tree.blocks.forEach((p, m) -> {
            if (m == Material.OAK_LOG && (p.y() < -20 || p.x() == -9 && p.z() == -11))
                assertEquals(m, original.get(p), "trunk changed at " + p);
        });
    }

    @Test void seededGiantOakExpandsByTheSameFactorOnBothAxesAndInHeight() {
        var tree = new Tree(100);
        tree.blocks.clear();
        new TreeBuilder(tree, new java.util.Random(42), TreeSpecies.OAK, data(Material.OAK_LOG),
                data(Material.OAK_LEAVES), TreeBuilder.TreeForm.FOREST)
                .buildGiant(new StructurePos(-9, -32, -11), 36, 36, 11);
        int height = tree.height(), radius = tree.radius(), zRadius = tree.zRadius();
        Map<StructurePos, Material> original = Map.copyOf(tree.blocks);
        CrownExpansion.expand(tree, tree.blocks.keySet(), -9, -11, 3, 1.35, CrownExpansionTest::data);
        assertEquals(height * 1.35, tree.height(), 1.5);
        assertEquals(radius * 1.35, tree.radius(), 1.5);
        assertEquals(zRadius * 1.35, tree.zRadius(), 1.5);
        original.forEach((p, m) -> {
            if (m == Material.OAK_LOG) assertEquals(m, tree.blocks.get(p));
        });
        tree.blocks.forEach((p, m) -> {
            if (m == Material.OAK_LOG && p.x() >= -9 && p.x() < -6 && p.z() >= -11 && p.z() < -8)
                assertEquals(m, original.get(p));
        });
    }

    private static BlockData data(Material material) {
        return (BlockData) Proxy.newProxyInstance(BlockData.class.getClassLoader(),
                new Class<?>[] {BlockData.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getMaterial" -> material;
                    case "clone" -> proxy;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    @Test void enlargedLeavesStopBelowExclusiveCeiling() {
        var tree = new Tree(1);
        tree.expand(1.35);
        assertEquals(0, tree.blocks.keySet().stream().mapToInt(StructurePos::y).max().orElseThrow());
        assertEquals(14, tree.radius());
    }

    private static final class Tree implements StructureAccess {
        final Map<StructurePos, Material> blocks = new HashMap<>();
        final int ceiling;
        Tree(int ceiling) {
            this.ceiling = ceiling;
            for (int y = -20; y < 0; y++)
                for (int x = -10; x <= 10; x++)
                    for (int z = -10; z <= 10; z++)
                        blocks.put(new StructurePos(-9 + x, y, -11 + z), Material.OAK_LEAVES);
            for (int y = -32; y < -1; y++) blocks.put(new StructurePos(-9, y, -11), Material.OAK_LOG);
        }
        void expand(double scale) {
            CrownExpansion.expand(this, new HashSet<>(blocks.keySet()), -9, -11, 1, scale, CrownExpansionTest::data);
        }
        int radius() {
            return blocks.entrySet().stream().filter(e -> e.getValue() == Material.OAK_LEAVES)
                    .mapToInt(e -> Math.abs(e.getKey().x() + 9)).max().orElseThrow();
        }
        int zRadius() {
            return blocks.entrySet().stream().filter(e -> e.getValue() == Material.OAK_LEAVES)
                    .mapToInt(e -> Math.abs(e.getKey().z() + 11)).max().orElseThrow();
        }
        int height() {
            var ys = blocks.entrySet().stream().filter(e -> e.getValue() == Material.OAK_LEAVES)
                    .mapToInt(e -> e.getKey().y()).summaryStatistics();
            return ys.getMax() - ys.getMin() + 1;
        }
        public boolean contains(int x, int y, int z) { return y >= -64 && y < ceiling; }
        public Material getType(int x, int y, int z) {
            assertTrue(contains(x,y,z));
            return blocks.getOrDefault(new StructurePos(x,y,z), Material.AIR);
        }
        public void setType(int x, int y, int z, Material m) {
            assertTrue(contains(x,y,z));
            blocks.put(new StructurePos(x,y,z), m);
        }
        public void setBlockData(int x, int y, int z, BlockData d) { setType(x,y,z,d.getMaterial()); }
    }
}
