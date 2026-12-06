package Vystorm.vystorm_core.packet.looks;

/**
 * Non-full block shapes a plugin can claim a look for with {@link BlockLooks#claimShaped}. A shaped look reserves every
 * state of one vanilla carrier block type of that shape; Core maps each state of the plugin's real block (facing, half,
 * stair shape, slab type, wall sides, waterlogged) to the carrier state with the same properties, so every orientation
 * shows the plugin's texture with the client physics of a real slab, stair or wall.
 *
 * <p>Carriers, in the order they are handed out (one carrier type per claimed look, shared by all plugins):
 * <ul>
 *   <li>{@link #SLAB}: {@code petrified_oak_slab} is never placed in survival and its real blocks are shown as the
 *       identical oak slab; then the four waxed cut copper slabs, whose real blocks are shown as the identical
 *       unwaxed slab. Copper slabs sound like copper, the petrified slab like wood.</li>
 *   <li>{@link #STAIRS}: the four waxed cut copper stairs (real ones shown as the identical unwaxed stairs; copper
 *       sound).</li>
 *   <li>{@link #WALL}: no vanilla wall has a look-alike twin, so a wall look takes a whole wall type nobody builds
 *       much with ({@code end_stone_brick_wall}, then {@code red_nether_brick_wall}, then {@code prismarine_wall}).
 *       Real walls of a claimed carrier type show the claimed look to players with the pack (stone sound).</li>
 * </ul>
 *
 * @since 0.82.0
 */
public enum LookShape {
    SLAB("slab"),
    STAIRS("stairs"),
    WALL("wall");

    private final String id;
    LookShape(String id) { this.id = id; }

    /** Lower-case name used in model paths, e.g. {@code stairs}. */
    public String id() { return id; }
}
