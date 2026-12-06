package Vystorm.vystorm_core.display.internal;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ItemDisplaysTest {
    @Test void given1206_whenPluginUsesManager_thenUnsupportedAndOperationsAreNoOps() {
        var manager = Vystorm.vystorm_core.display.ClientDisplaysInterface.DEFAULT;
        try (var bukkit = mockStatic(org.bukkit.Bukkit.class)) {
            bukkit.when(org.bukkit.Bukkit::isPrimaryThread).thenReturn(true);
            bukkit.when(org.bukkit.Bukkit::getBukkitVersion).thenReturn("1.20.6-R0.1-SNAPSHOT");
            bukkit.when(org.bukkit.Bukkit::getName).thenReturn("Paper");
            bukkit.when(org.bukkit.Bukkit::getLogger).thenReturn(java.util.logging.Logger.getAnonymousLogger());
            assertFalse(manager.supported());
            assertFalse(manager.itemDisplaysSupported());
            bukkit.verify(org.bukkit.Bukkit::getWorlds, never());
            assertEquals(-1, manager.spawn(null, null, null, null));
            manager.move(null, 17, null);
            manager.item(null, 17, null);
            manager.remove(null, 17);
            manager.removeAll(null, null);
        } finally { ItemDisplays.shutdown(); }
    }

    @Test void givenUnsupported_whenCalled_thenNoPacketsOrOwnershipNeeded() {
        var displays = new ItemDisplays(null);
        assertEquals(-1, displays.spawn(null, null, null, null, null));
        displays.move(null, 1, null);
        displays.item(null, 1, null);
        displays.remove(null, 1);
    }

    @Test void givenTwoOwners_whenOneReleased_thenOnlyTheirViewerIdsDisappear() throws Exception {
        var packets = mock(ItemPackets.class);
        var displays = new ItemDisplays(packets);
        var a = mock(Plugin.class);
        var b = mock(Plugin.class);
        when(a.isEnabled()).thenReturn(true);
        when(b.isEnabled()).thenReturn(true);
        var player = mock(Player.class);
        var world = mock(World.class);
        when(player.getWorld()).thenReturn(world);
        when(player.isOnline()).thenReturn(true);
        var at = new Location(world, 1, 2, 3);
        when(packets.spawn(player, at, null, null)).thenReturn(41, 42);
        displays.spawn(a, player, at, null, null);
        displays.spawn(b, player, at, null, null);
        var other = mock(Player.class);
        when(other.isOnline()).thenReturn(true);
        when(other.getWorld()).thenReturn(world);
        when(packets.spawn(other, at, null, null)).thenReturn(43);
        displays.spawn(a, other, at, null, null);
        displays.remove(other, 41, 42);
        displays.move(player, 42, at);
        verify(packets).move(player, 42, at);
        displays.release(a);
        verify(packets).remove(other, 43);
        verify(packets).remove(player, 41);
        displays.item(player, 41, null);
        verify(packets, never()).item(player, 41, null);
        displays.clear(player);
        verify(packets).remove(player, 42);
    }
}
