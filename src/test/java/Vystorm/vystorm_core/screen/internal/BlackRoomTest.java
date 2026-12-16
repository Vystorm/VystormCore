package Vystorm.vystorm_core.screen.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class BlackRoomTest {
    private final World world = mock(World.class);
    private final Map<String, BlockData> real = new HashMap<>();
    private final BlockData air = mock(BlockData.class), concrete = mock(BlockData.class), grass = mock(BlockData.class);

    private static String key(Location at) { return at.getBlockX() + "," + at.getBlockY() + "," + at.getBlockZ(); }

    private Player viewer() {
        Player p = mock(Player.class);
        when(p.isOnline()).thenReturn(true);
        when(p.getWorld()).thenReturn(world);
        when(world.getBlockAt(any(Location.class))).thenAnswer(inv -> {
            Location at = inv.getArgument(0);
            Block block = mock(Block.class);
            when(block.getBlockData()).thenAnswer(i -> real.getOrDefault(key(at), air));
            return block;
        });
        return p;
    }

    @SuppressWarnings("unchecked")
    private List<Map<Location, BlockData>> sent(Player p, int times) {
        ArgumentCaptor<Map<Location, BlockData>> changes = ArgumentCaptor.forClass(Map.class);
        verify(p, times(times)).sendMultiBlockChange(changes.capture());
        return changes.getAllValues();
    }

    @Test void givenWorldBlockInRoomChanges_whenTicked_thenOnlyThatCellGetsTheRoomBlockAgain() {
        Player p = viewer();
        try (var bukkit = mockStatic(org.bukkit.Bukkit.class)) {
            bukkit.when(() -> org.bukkit.Bukkit.createBlockData(Material.AIR)).thenReturn(air);
            bukkit.when(() -> org.bukkit.Bukkit.createBlockData(Material.BLACK_CONCRETE)).thenReturn(concrete);
            var room = new BlackRoom(new Location(world, 10.5, 65.9, 10.5));
            assertTrue(room.show(p, null));
            // nothing changed: no packet
            for (int i = 0; i < BlackRoom.RECHECK_TICKS; i++) room.tick(p);
            sent(p, 1);
            // snow settles on a wall cell (12, 64, 10) and a block appears inside (11, 65, 10): the client got the real ones
            real.put("12,64,10", grass);
            real.put("11,65,10", grass);
            for (int i = 0; i < BlackRoom.RECHECK_TICKS; i++) room.tick(p);
            var again = sent(p, 2).get(1);
            assertEquals(2, again.size());
            again.forEach((at, data) -> assertEquals(key(at).equals("12,64,10") ? concrete : air, data, key(at)));
            // once re-sent, the same world block is not sent again
            for (int i = 0; i < BlackRoom.RECHECK_TICKS; i++) room.tick(p);
            sent(p, 2);
        }
    }

    @Test void givenTicksPass_whenResendDue_thenWholeRoomSentAgain() {
        Player p = viewer();
        try (var bukkit = mockStatic(org.bukkit.Bukkit.class)) {
            bukkit.when(() -> org.bukkit.Bukkit.createBlockData(Material.AIR)).thenReturn(air);
            bukkit.when(() -> org.bukkit.Bukkit.createBlockData(Material.BLACK_CONCRETE)).thenReturn(concrete);
            var room = new BlackRoom(new Location(world, 0.5, 65.9, 0.5));
            assertTrue(room.show(p, null));
            for (int i = 0; i < BlackRoom.RESEND_TICKS; i++) room.tick(p);
            assertEquals(125, sent(p, 2).get(1).size());
        }
    }

    @Test void givenNextScreensRoomOverlaps_whenOldRoomClosed_thenSharedCellsAreNotRestored() {
        Player p = viewer();
        try (var bukkit = mockStatic(org.bukkit.Bukkit.class)) {
            bukkit.when(() -> org.bukkit.Bukkit.createBlockData(Material.AIR)).thenReturn(air);
            bukkit.when(() -> org.bukkit.Bukkit.createBlockData(Material.BLACK_CONCRETE)).thenReturn(concrete);
            var old = new BlackRoom(new Location(world, 10.5, 65.9, 10.5));
            assertTrue(old.show(p, null));
            // the next screen sits one block east: 100 of the 125 cells are shared
            var next = new BlackRoom(new Location(world, 11.5, 65.9, 10.5));
            assertTrue(next.show(p, null));
            old.close(p, Set.copyOf(next.cells()));
            var restored = sent(p, 3).get(2);
            assertEquals(25, restored.size());
            restored.keySet().forEach(at -> assertEquals(8, at.getBlockX(), key(at)));
        }
    }
}
