package Vystorm.vystorm_core.quest.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.*;
import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.quest.*;
import Vystorm.vystorm_core._coreMethods.eventRegulator.*;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.junit.jupiter.api.Test;

class QuestStagesTest {
    @Test void observersSkipProtectedActionsAndShareAnAllowedBlockWithNearbyPartyOnce() {
        var owner = EventStageTesting.plugin("test");
        var stages = EventStageTesting.detached();
        var api = mock(API.class,RETURNS_DEEP_STUBS);
        var quests = mock(QuestInterface.class);
        when(api.quests()).thenReturn(quests);
        when(api.priority().stages()).thenReturn(stages.stages());
        when(quests.rules()).thenReturn(new QuestRules(2,1,1,true,java.time.ZoneOffset.UTC,java.time.LocalTime.NOON,true,true));
        new QuestRuntime(api).observe(owner);
        for (var event : List.of(BlockBreakEvent.class,BlockPlaceEvent.class,PlayerHarvestBlockEvent.class,
                CraftItemEvent.class,FurnaceExtractEvent.class,PlayerFishEvent.class,EntityBreedEvent.class,
                PlayerMoveEvent.class,EntityDeathEvent.class,PlayerInteractEntityEvent.class,PlayerInteractEvent.class)) {
            var handlers = stages.handlers(event);
            assertEquals(1,handlers.size(),event.getSimpleName());
            assertEquals(EventStage.OBSERVE,handlers.getFirst().stage());
            assertFalse(handlers.getFirst().receivesCancelled());
        }
        var p = mock(Player.class);
        var member = mock(Player.class);
        when(p.getUniqueId()).thenReturn(UUID.randomUUID());
        when(member.getUniqueId()).thenReturn(UUID.randomUUID());
        when(api.parties().nearbyMembers(p,32)).thenReturn(List.of(p,member));
        var block = mock(Block.class);
        when(block.getType()).thenReturn(Material.STONE);
        var event = new BlockBreakEvent(block,p);
        event.setCancelled(true);
        stages.fire(event);
        verify(quests,never()).advance(any(),anyString(),anyString(),anyInt());
        event.setCancelled(false);
        stages.fire(event);
        for (var player : List.of(p,member)) verify(quests).advance(player,"break","STONE",1);
    }
}
