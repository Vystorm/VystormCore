package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core.compat.PlatformCompat;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;

/**
 * One viewer's block and map-frame packets, centred on the block containing their seated eye (the "dark" screen
 * background, owner decision 2026-12-15): a 5x5x5 black concrete shell around 3x3x3 air whose inner faces are covered
 * with glowing, invisible item frames holding one black map (only for clients that draw maps before text, 26.3 and
 * newer: 26.2 draws maps after all text, over the see-through panel, so there the concrete stays bare). The panel's stacking layers reach 1.5 blocks from the eye,
 * farther than these walls (the 5x5x5 froglight shell cut the panel corners before 9d6bc899 widened it), so in this room
 * the screen is drawn nearer and smaller by {@link #fit}; it looks the same.
 */
final class BlackRoom {
    /** Shell blocks lie at distance {@code SHELL} from the centre block, the black frames one cell inside. */
    static final int SHELL = 2;
    /** Farthest panel point per unit of PINNED distance: layer 0 (ScreenGeometry.LAYER_FAR), plus room for its corners. */
    static final double PANEL_REACH = 1.5 * 1.06;
    /** A frame with its map stands this far out of the wall. */
    static final double FRAME_DEPTH = 0.07;

    private final Location centre;
    private final List<Location> cells = new ArrayList<>(125);
    /** What this room shows in each cell (black concrete or air). */
    private final Map<Location, BlockData> shown = new LinkedHashMap<>();
    /** The world's block in each cell when the room was last sent; a change means the client got the real block. */
    private final Map<Location, BlockData> world = new LinkedHashMap<>();
    private int ticks;
    private Runnable removeFrames;

    BlackRoom(Location eye) {
        centre = new Location(eye.getWorld(), eye.getBlockX(), eye.getBlockY(), eye.getBlockZ());
    }

    /** {@code frames} null: bare black concrete walls, no frames (clients that draw maps after text, 26.2). */
    boolean show(Player viewer, ScreenMapFrames frames) {
        List<ScreenMapCodec.Placement> placements = new ArrayList<>(54);
        // Frame anchors occupy the inner cell immediately in front of their support.
        int in = SHELL - 1;
        for (int u = -in; u <= in; u++) for (int v = -in; v <= in; v++) {
            placements.add(frame(-in, u, v, BlockFace.EAST));
            placements.add(frame(in, u, v, BlockFace.WEST));
            placements.add(frame(u, -in, v, BlockFace.UP));
            placements.add(frame(u, in, v, BlockFace.DOWN));
            placements.add(frame(u, v, -in, BlockFace.SOUTH));
            placements.add(frame(u, v, in, BlockFace.NORTH));
        }
        BlockData air, shell;
        try {
            air = Material.AIR.createBlockData();
            shell = Material.BLACK_CONCRETE.createBlockData();
        } catch (RuntimeException | LinkageError noBlocks) {
            return false;
        }
        removeFrames = frames == null ? () -> { } : frames.showRoom(viewer, placements);
        if (removeFrames == null) return false;
        Map<Location, BlockData> changes = new LinkedHashMap<>();
        for (int x = -SHELL; x <= SHELL; x++) for (int y = -SHELL; y <= SHELL; y++) for (int z = -SHELL; z <= SHELL; z++) {
            Location at = centre.clone().add(x, y, z);
            changes.put(at, Math.abs(x) == SHELL || Math.abs(y) == SHELL || Math.abs(z) == SHELL ? shell : air);
        }
        cells.addAll(changes.keySet());
        shown.putAll(changes);
        for (Location at : cells) {
            try { world.put(at, at.getBlock().getBlockData()); } catch (RuntimeException | LinkageError unknown) { world.clear(); break; }
        }
        try {
            PlatformCompat.sendMultiBlockChange(viewer, changes);
        } catch (RuntimeException | LinkageError failure) {
            // the room could not be sent: frames and any cells away again, the caller hides blocks the old way
            close(viewer);
            cells.clear();
            return false;
        }
        return true;
    }

    /** Re-asserts every {@link #RECHECK_TICKS} ticks, the whole room every {@link #RESEND_TICKS}. */
    static final int RECHECK_TICKS = 5, RESEND_TICKS = 100;

    /**
     * Once per follow tick, on the viewer's thread. The room exists only on the client: any change of a real block in it
     * (snow settling, a portal or wall being built, a plant growing) reaches the viewer as the real block and punched a
     * hole into the room. 26.2 showed the world through it, beside and over the panel (proof run 2026-12-16: sky and a
     * snow layer through the probe grid, a stone wall at the Gallery panel's corner); 26.3 hid it behind its black maps.
     * Every few ticks the cells whose world block changed get the room's block again; now and then the whole room is sent
     * again, for changes that went back to the old block in between.
     */
    void tick(Player viewer) {
        if (cells.isEmpty() || !viewer.isOnline() || !centre.getWorld().equals(viewer.getWorld())) return;
        ticks++;
        boolean all = ticks % RESEND_TICKS == 0 || world.isEmpty();
        if (!all && ticks % RECHECK_TICKS != 0) return;
        Map<Location, BlockData> changes = new LinkedHashMap<>();
        for (Location at : cells) {
            BlockData now;
            try { now = at.getBlock().getBlockData(); } catch (RuntimeException | LinkageError unknown) { now = null; }
            BlockData before = world.get(at);
            if (now != null) world.put(at, now);
            if (all || now == null || !now.equals(before)) changes.put(at, shown.get(at));
        }
        if (changes.isEmpty()) return;
        try { PlatformCompat.sendMultiBlockChange(viewer, changes); } catch (RuntimeException | LinkageError failure) { }
    }

    /**
     * Factor (at most 1) for the PINNED distance, so everything of the screen stays in front of the black maps: the free
     * space from the eye to the nearest framed wall, divided by how far the screen reaches at distance 1 ({@code reach}:
     * the panel's farthest layer at the corners of the view). The panel's item icons are depth-tested: beyond the walls
     * they would vanish.
     */
    double fit(Location eye, double reach) {
        int in = SHELL - 1;
        double[] at = { eye.getX(), eye.getY(), eye.getZ() };
        int[] c = { centre.getBlockX(), centre.getBlockY(), centre.getBlockZ() };
        double free = Double.MAX_VALUE;
        for (int axis = 0; axis < 3; axis++) free = Math.min(free, Math.min(at[axis] - (c[axis] - in), c[axis] + in + 1 - at[axis]));
        return Math.max(0.2, Math.min(1.0, (free - FRAME_DEPTH) / Math.max(PANEL_REACH, reach)));
    }

    private ScreenMapCodec.Placement frame(int x, int y, int z, BlockFace face) {
        return new ScreenMapCodec.Placement(centre.getBlockX() + x, centre.getBlockY() + y, centre.getBlockZ() + z, face, 0);
    }

    void close(Player viewer) {
        close(viewer, java.util.Set.of());
    }

    /** The cells this room set for its viewer (block-aligned, in the viewer's world). */
    List<Location> cells() {
        return java.util.Collections.unmodifiableList(cells);
    }

    /**
     * Gives the world back, except cells in {@code keep}: they belong to the screen that replaced this one (its own room
     * or blocks it shows as air). Restoring them too punched holes into the new room where the two overlap, seen on 26.2
     * as sky or a stone block through the panel (26.3 hid them behind its black maps).
     */
    void close(Player viewer, java.util.Collection<Location> keep) {
        Runnable frames = removeFrames;
        removeFrames = null;
        if (frames != null) {
            try { frames.run(); } catch (RuntimeException | LinkageError gone) { }
        }
        // another world (teleport, respawn): the client got fresh chunks there, nothing of the room is left to undo
        if (cells.isEmpty() || !viewer.isOnline() || !centre.getWorld().equals(viewer.getWorld())) return;
        Map<Location, BlockData> changes = new LinkedHashMap<>();
        Map<Location, TileState> tiles = new LinkedHashMap<>();
        for (Location at : cells) {
            if (keep.contains(at)) continue;
            var block = at.getBlock();
            changes.put(at, block.getBlockData());
            try { if (block.getState() instanceof TileState tile) tiles.put(at, tile); }
            catch (RuntimeException | LinkageError noState) { }
        }
        if (!changes.isEmpty()) PlatformCompat.sendMultiBlockChange(viewer, changes);
        // a block change alone leaves signs, banners and heads empty on the client: their contents follow
        for (var tile : tiles.entrySet()) {
            try { viewer.sendBlockUpdate(tile.getKey(), tile.getValue()); }
            catch (RuntimeException | LinkageError older) { break; }   // servers without sendBlockUpdate
        }
    }
}
