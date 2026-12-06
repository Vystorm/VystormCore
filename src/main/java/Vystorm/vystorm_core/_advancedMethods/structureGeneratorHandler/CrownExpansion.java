package Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Leaves;

final class CrownExpansion {
    private static final int[][] FACES = {{1,0,0},{-1,0,0},{0,0,1},{0,0,-1},{0,1,0},{0,-1,0}};
    private static final int MAX_DISTANCE = 6;
    private CrownExpansion() {}

    static void expand(StructureAccess access, Set<StructurePos> planned, int baseX, int baseZ, int width,
                       double scale, Function<Material, BlockData> data) {
        if (!Double.isFinite(scale) || scale < 1 || scale > 2 || width < 1)
            throw new IllegalArgumentException("Invalid crown dimensions");
        if (scale == 1) return;
        Map<StructurePos, Material> leaves = new LinkedHashMap<>();
        Map<StructurePos, Material> wood = new LinkedHashMap<>();
        int bottom = Integer.MAX_VALUE;
        for (StructurePos p : planned) {
            if (!access.contains(p.x(), p.y(), p.z())) continue;
            Material m = access.getType(p.x(), p.y(), p.z());
            if (TreeSpecies.isLog(m)) wood.put(p, m);
            if (!TreeSpecies.isLeaves(m)) continue;
            leaves.put(p, m);
            bottom = Math.min(bottom, p.y());
        }
        if (leaves.isEmpty() || wood.isEmpty()) return;
        double cx = baseX + (width - 1) / 2.0, cz = baseZ + (width - 1) / 2.0;
        // Keep the bottom face of the crown at its original height above the trunk.
        double cy = bottom - 0.5;
        Map<StructurePos, Material> additions = new LinkedHashMap<>();
        // Transform whole voxel intervals. Adjacent source voxels share a boundary even at fractional scales.
        leaves.forEach((p, m) -> {
            int endX = boundary(p.x()+1, cx, scale), endY = boundary(p.y()+1, cy, scale);
            int endZ = boundary(p.z()+1, cz, scale);
            for (int x = boundary(p.x(), cx, scale); x < endX; x++)
                for (int y = boundary(p.y(), cy, scale); y < endY; y++)
                    for (int z = boundary(p.z(), cz, scale); z < endZ; z++) {
                        if (!access.contains(x,y,z)) continue;
                        Material current = access.getType(x,y,z);
                        if (current == Material.AIR || current == Material.CAVE_AIR || current == Material.VOID_AIR)
                            additions.put(new StructurePos(x,y,z), m);
                    }
        });
        if (additions.isEmpty()) return;
        leaves.putAll(additions);

        // Route twigs from existing wood through the crown. Never grow wood inside the trunk square.
        Map<StructurePos, StructurePos> parent = new HashMap<>();
        var queue = new ArrayDeque<>(wood.keySet());
        while (!queue.isEmpty()) {
            var p = queue.removeFirst();
            for (int[] d : FACES) {
                var n = p.add(d[0], d[1], d[2]);
                if (n.x() >= baseX && n.x() < baseX + width && n.z() >= baseZ && n.z() < baseZ + width) continue;
                if (leaves.containsKey(n) && parent.putIfAbsent(n, p) == null) queue.addLast(n);
            }
        }
        Material branch = wood.values().iterator().next();
        // Keep the outer six blocks leafy. Only lengthen a branch if an added leaf would otherwise decay.
        Map<StructurePos, Integer> distances = new HashMap<>();
        queue.addAll(wood.keySet());
        updateDistances(leaves, distances, queue);
        for (StructurePos tip : additions.keySet()) {
            if (distances.containsKey(tip)) continue;
            StructurePos p = tip;
            for (int i = 0; i < MAX_DISTANCE && p != null; i++) p = parent.get(p);
            while (p != null && !wood.containsKey(p)) {
                wood.put(p, branch);
                leaves.remove(p);
                distances.put(p, 0);
                queue.addLast(p);
                access.setType(p.x(), p.y(), p.z(), branch);
                p = parent.get(p);
            }
            updateDistances(leaves, distances, queue);
        }
        Map<Material, BlockData[]> leafData = new java.util.EnumMap<>(Material.class);
        additions.forEach((p, m) -> {
            Integer distance = distances.get(p);
            if (distance == null || distance == 0) return;
            BlockData[] byDistance = leafData.computeIfAbsent(m, unused -> new BlockData[MAX_DISTANCE + 1]);
            if (byDistance[distance] == null) {
                BlockData block = data.apply(m);
                if (block instanceof Leaves foliage) foliage.setDistance(distance);
                byDistance[distance] = block;
            }
            access.setBlockData(p.x(), p.y(), p.z(), byDistance[distance]);
        });
    }

    private static void updateDistances(Map<StructurePos, Material> leaves, Map<StructurePos, Integer> distances,
                                        ArrayDeque<StructurePos> queue) {
        while (!queue.isEmpty()) {
            var p = queue.removeFirst();
            int next = distances.getOrDefault(p, 0) + 1;
            if (next > MAX_DISTANCE) continue;
            for (int[] d : FACES) {
                var n = p.add(d[0], d[1], d[2]);
                if (!leaves.containsKey(n) || distances.getOrDefault(n, Integer.MAX_VALUE) <= next) continue;
                distances.put(n, next);
                queue.addLast(n);
            }
        }
    }

    private static int boundary(int coordinate, double center, double scale) {
        return (int) Math.ceil(center + (coordinate - center - 0.5) * scale);
    }
}
