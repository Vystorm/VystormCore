package Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.function.Function;
import org.bukkit.Material;

/**
 * The sapling tree species Core can grow. Species added to the game after Paper 1.20.6 (pale oak, poplar) are
 * resolved by name when the class loads: on a server without them the constant still exists, its materials fall back
 * to oak and {@link #available()} answers {@code false}; {@link #fromLog}, {@link #fromSapling} and {@link #fromLeaves}
 * never return such a species.
 */
public enum TreeSpecies {
    OAK(Material.OAK_SAPLING, Material.OAK_LOG, Material.OAK_LEAVES, Shape.ROUND, 5, 11),
    BIRCH(Material.BIRCH_SAPLING, Material.BIRCH_LOG, Material.BIRCH_LEAVES, Shape.ROUND, 6, 10),
    SPRUCE(Material.SPRUCE_SAPLING, Material.SPRUCE_LOG, Material.SPRUCE_LEAVES, Shape.CONIFER, 7, 12),
    JUNGLE(Material.JUNGLE_SAPLING, Material.JUNGLE_LOG, Material.JUNGLE_LEAVES, Shape.ROUND, 17, 26),
    ACACIA(Material.ACACIA_SAPLING, Material.ACACIA_LOG, Material.ACACIA_LEAVES, Shape.UMBRELLA, 10, 15),
    DARK_OAK(Material.DARK_OAK_SAPLING, Material.DARK_OAK_LOG, Material.DARK_OAK_LEAVES, Shape.ROUND, 6, 9),
    MANGROVE(Material.MANGROVE_PROPAGULE, Material.MANGROVE_LOG, Material.MANGROVE_LEAVES, Shape.MANGROVE, 6, 10),
    CHERRY(Material.CHERRY_SAPLING, Material.CHERRY_LOG, Material.CHERRY_LEAVES, Shape.UMBRELLA, 11, 16),
    PALE_OAK(Resolved.of("PALE_OAK_SAPLING", "PALE_OAK_LOG", new String[]{"PALE_OAK_LEAVES"}, new int[]{1},
            TreeSpecies::byName), Shape.ROUND, 7, 10),
    /** Minecraft 26.3: one sapling, one log, three leaf colours (orange is the default, then red, then yellow).
     * @since 0.74.0 */
    POPLAR(Resolved.of("POPLAR_SAPLING", "POPLAR_LOG",
            new String[]{"ORANGE_POPLAR_LEAVES", "RED_POPLAR_LEAVES", "YELLOW_POPLAR_LEAVES"}, new int[]{240, 200, 90},
            TreeSpecies::byName), Shape.ROUND, 7, 11);

    private static final Set<Material> ALL_LOGS = EnumSet.noneOf(Material.class);
    private static final Set<Material> ALL_LEAVES = EnumSet.noneOf(Material.class);
    static { for (TreeSpecies species : values()) { ALL_LOGS.add(species.log); ALL_LEAVES.addAll(species.leafVariants); } }

    public final Material sapling;
    public final Material log;
    /** The default leaves; species with several leaf colours list all of them in {@link #leafVariants()}. */
    public final Material leaves;
    public final Shape shape;
    public final int minHeight;
    public final int maxHeight;
    private final boolean available;
    private final List<Material> leafVariants;
    private final int[] leafWeights;

    TreeSpecies(Material sapling, Material log, Material leaves, Shape shape, int minHeight, int maxHeight) {
        this(new Resolved(sapling, log, List.of(leaves), new int[]{1}, true), shape, minHeight, maxHeight);
    }

    TreeSpecies(Resolved resolved, Shape shape, int minHeight, int maxHeight) {
        this.sapling = resolved.sapling(); this.log = resolved.log(); this.leaves = resolved.leaves().get(0);
        this.leafVariants = resolved.leaves(); this.leafWeights = resolved.weights(); this.available = resolved.available();
        this.shape = shape; this.minHeight = minHeight; this.maxHeight = maxHeight;
    }

    /** Whether this server has the species' blocks. {@code false} for {@link #POPLAR} before Minecraft 26.3 and for
     * {@link #PALE_OAK} before 1.21.4; such a species carries oak materials and must not be grown.
     * @since 0.74.0 */
    public boolean available() { return available; }

    /** All leaf blocks of this species, {@link #leaves} first. One entry for every species except {@link #POPLAR}
     * (orange, red, yellow); one entry (the oak fallback) while the species is not {@link #available()}.
     * @since 0.74.0 */
    public List<Material> leafVariants() { return leafVariants; }

    /** Leaves for one tree: {@link #leaves} for single-colour species (without touching {@code random}); otherwise one
     * of {@link #leafVariants()} weighted like the game's dappled forest (poplar: orange 240, red 200, yellow 90).
     * @since 0.74.0 */
    public Material pickLeaves(Random random) {
        if (leafVariants.size() == 1) return leaves;
        Objects.requireNonNull(random, "random");
        return leafVariants.get(pick(leafWeights, random.nextInt(total(leafWeights))));
    }

    /** {@link #pickLeaves(Random)} from a seed, for pure plans that carry a seed instead of a {@link Random}.
     * @since 0.74.0 */
    public Material pickLeaves(long seed) {
        if (leafVariants.size() == 1) return leaves;
        return leafVariants.get(pick(leafWeights, (int) Long.remainderUnsigned(mix(seed), total(leafWeights))));
    }

    public static TreeSpecies fromLog(Material material) { for (TreeSpecies species : values()) if (species.available && species.log == material) return species; return null; }
    public static TreeSpecies fromSapling(Material material) { for (TreeSpecies species : values()) if (species.available && species.sapling == material) return species; return null; }
    /** The species whose {@link #leafVariants()} contain this block, or null. @since 0.74.0 */
    public static TreeSpecies fromLeaves(Material material) { for (TreeSpecies species : values()) if (species.available && species.leafVariants.contains(material)) return species; return null; }
    public static boolean isLog(Material material) { return ALL_LOGS.contains(material); }
    /** True for the leaves of every species, all colours included. */
    public static boolean isLeaves(Material material) { return ALL_LEAVES.contains(material); }

    private static Material byName(String name) { return Vystorm.vystorm_core.compat.ServerCompat.material(name, null); }
    private static int total(int[] weights) { int sum = 0; for (int weight : weights) sum += weight; return sum; }
    private static int pick(int[] weights, int roll) {
        for (int i = 0; i < weights.length; i++) { roll -= weights[i]; if (roll < 0) return i; }
        return weights.length - 1;
    }
    private static long mix(long h) {
        h ^= h >>> 33; h *= 0xff51afd7ed558ccdL; h ^= h >>> 33; h *= 0xc4ceb9fe1a85ec53L; h ^= h >>> 33; return h;
    }

    /** Materials of a species found by name; all of them or none (then oak). Package-private for tests that feed
     * another server's material table. */
    record Resolved(Material sapling, Material log, List<Material> leaves, int[] weights, boolean available) {
        static Resolved of(String sapling, String log, String[] leaves, int[] weights, Function<String, Material> lookup) {
            Material s = lookup.apply(sapling), l = lookup.apply(log);
            List<Material> found = new ArrayList<>();
            for (String name : leaves) found.add(lookup.apply(name));
            if (s == null || l == null || found.contains(null))
                return new Resolved(Material.OAK_SAPLING, Material.OAK_LOG, List.of(Material.OAK_LEAVES), new int[]{1}, false);
            return new Resolved(s, l, Collections.unmodifiableList(found), weights.clone(), true);
        }
    }

    public enum Shape { ROUND, CONIFER, UMBRELLA, MANGROVE }
}
