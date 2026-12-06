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
 * One viewer's block and map-frame packets, centred on the block containing their seated eye. The shell is 7x7x7: even with the viewer seated
 * on the block centre, the 5x5x5 shell cut the panel corners of a wide window when the camera turned to a button (proof picture).
 */
final class BlackRoom {
    /** Shell blocks lie at distance {@code SHELL} from the centre block, the black frames one cell inside. */
    static final int SHELL = 3;

    private final Location centre;
    private final List<Location> cells = new ArrayList<>(343);
    private Runnable removeFrames;

    BlackRoom(Location eye) {
        centre = new Location(eye.getWorld(), eye.getBlockX(), eye.getBlockY(), eye.getBlockZ());
    }

    boolean show(Player viewer, ScreenMapFrames frames) {
        List<ScreenMapCodec.Placement> placements = new ArrayList<>(150);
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
        removeFrames = frames.showRoom(viewer, placements);
        if (removeFrames == null) return false;
        var air = Material.AIR.createBlockData();
        var light = Material.PEARLESCENT_FROGLIGHT.createBlockData();
        Map<Location, BlockData> changes = new LinkedHashMap<>();
        for (int x = -SHELL; x <= SHELL; x++) for (int y = -SHELL; y <= SHELL; y++) for (int z = -SHELL; z <= SHELL; z++) {
            Location at = centre.clone().add(x, y, z);
            changes.put(at, Math.abs(x) == SHELL || Math.abs(y) == SHELL || Math.abs(z) == SHELL ? light : air);
        }
        cells.addAll(changes.keySet());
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

    private ScreenMapCodec.Placement frame(int x, int y, int z, BlockFace face) {
        return new ScreenMapCodec.Placement(centre.getBlockX() + x, centre.getBlockY() + y, centre.getBlockZ() + z, face, 0);
    }

    void close(Player viewer) {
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
            var block = at.getBlock();
            changes.put(at, block.getBlockData());
            try { if (block.getState() instanceof TileState tile) tiles.put(at, tile); }
            catch (RuntimeException | LinkageError noState) { }
        }
        PlatformCompat.sendMultiBlockChange(viewer, changes);
        // a block change alone leaves signs, banners and heads empty on the client: their contents follow
        for (var tile : tiles.entrySet()) {
            try { viewer.sendBlockUpdate(tile.getKey(), tile.getValue()); }
            catch (RuntimeException | LinkageError older) { break; }   // servers without sendBlockUpdate
        }
    }
}
