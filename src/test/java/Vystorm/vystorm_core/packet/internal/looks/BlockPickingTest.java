package Vystorm.vystorm_core.packet.internal.looks;

import java.util.UUID;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.block.Block;
import org.bukkit.inventory.*;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BlockPickingTest {
    @Test void givenRegisteredPickers_whenValid_thenFirstAnswerWinsAndInvalidRequestsSkipProviders() {
        var picks = new BlockPicking();
        var owner = mock(Plugin.class);
        when(owner.isEnabled()).thenReturn(true);
        var player = mock(Player.class);
        var world = mock(World.class);
        var id = UUID.randomUUID();
        when(world.getUID()).thenReturn(id);
        when(world.getMaxHeight()).thenReturn(320);
        when(world.isChunkLoaded(0,0)).thenReturn(true);
        when(world.getBlockAt(6,64,0)).thenReturn(mock(Block.class));
        when(player.isOnline()).thenReturn(true);
        when(player.getWorld()).thenReturn(world);
        when(player.getEyeLocation()).thenReturn(new Location(world,0,64,0));
        when(player.getGameMode()).thenReturn(GameMode.CREATIVE);
        var inv = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(inv);
        var stack = mock(ItemStack.class);
        when(stack.clone()).thenReturn(stack);
        var calls = new java.util.ArrayList<Integer>();
        picks.add(owner,(p,b) -> { calls.add(1); return null; });
        picks.add(owner,(p,b) -> { calls.add(2); return stack; });
        picks.add(owner,(p,b) -> { calls.add(3); return stack; });
        assertTrue(picks.pick(player,id,6,64,0));
        verify(inv).setItem(0,stack);
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        var original = mock(ItemStack.class);
        var matching = mock(ItemStack.class);
        var contents = new ItemStack[36];
        contents[0] = original;
        contents[13] = matching;
        when(inv.getStorageContents()).thenReturn(contents);
        when(stack.isSimilar(matching)).thenReturn(true);
        assertTrue(picks.pick(player,id,6,64,0));
        verify(inv).setItem(13,original);
        verify(inv).setItem(0,matching);
        contents[13] = null;
        clearInvocations(inv);
        assertTrue(picks.pick(player,id,6,64,0));
        verify(inv,never()).setItem(anyInt(),any());
        assertEquals(java.util.List.of(1,2,1,2,1,2),calls);
        calls.clear();
        picks.pick(player,UUID.randomUUID(),6,64,0);
        picks.pick(player,id,7,64,0);
        picks.pick(player,id,0,320,0);
        picks.pick(player,id,32,64,0);
        when(player.getGameMode()).thenReturn(GameMode.SPECTATOR);
        picks.pick(player,id,6,64,0);
        assertTrue(calls.isEmpty());
        verify(world,times(3)).getBlockAt(anyInt(),anyInt(),anyInt());
        when(player.getGameMode()).thenReturn(GameMode.CREATIVE);
        picks.remove(owner);
        assertFalse(picks.pick(player,id,6,64,0));
        assertTrue(calls.isEmpty());
    }
}
