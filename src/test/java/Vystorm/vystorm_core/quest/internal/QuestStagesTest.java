package Vystorm.vystorm_core.quest.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.*;
import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.quest.*;
import Vystorm.vystorm_core._coreMethods.eventRegulator.*;
import Vystorm.vystorm_core.offer.*;
import org.bukkit.Material;
import org.bukkit.plugin.Plugin;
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

    static final class Probe extends BlockBreakEvent implements GatherProbe {
        Probe(Block block, Player player) { super(block,player); }
    }
    private final Plugin owner = EventStageTesting.plugin("test");
    private final EventStageTesting stages = EventStageTesting.detached();
    private final QuestInterface quests = mock(QuestInterface.class);
    private final PlacedMarks placed = new PlacedMarks(new org.bukkit.NamespacedKey("test","placed"));
    private final Player miner = mock(Player.class);
    private void observe() {
        var api = mock(API.class,RETURNS_DEEP_STUBS);
        when(api.quests()).thenReturn(quests);
        when(api.priority().stages()).thenReturn(stages.stages());
        when(quests.rules()).thenReturn(QuestRules.DEFAULT);
        when(miner.getUniqueId()).thenReturn(UUID.randomUUID());
        new QuestRuntime(api,placed).observe(owner);
    }
    private static Block block(org.bukkit.World world, Material type, int x) {
        var block = mock(Block.class);
        when(block.getType()).thenReturn(type);
        when(block.getWorld()).thenReturn(world);
        when(block.getX()).thenReturn(x);
        return block;
    }
    private static org.bukkit.World world() {
        var world = mock(org.bukkit.World.class,RETURNS_DEEP_STUBS);
        when(world.getUID()).thenReturn(UUID.randomUUID());
        when(world.isChunkLoaded(anyInt(),anyInt())).thenReturn(true);
        when(world.getChunkAt(anyInt(),anyInt()).getPersistentDataContainer().get(any(),eq(org.bukkit.persistence.PersistentDataType.INTEGER_ARRAY))).thenReturn(null);
        return world;
    }

    @Test void aProbeCountsNothingAndTheGatherEventAfterwardsCountsEveryBlockOnce() {
        observe();
        var world = world();
        for (int x = 0; x < 3; x++) stages.fire(new Probe(block(world,Material.OAK_LOG,x),miner));
        verify(quests,never()).advance(any(),anyString(),anyString(),anyInt());
        stages.fire(new GatherEvent(miner,GatherEvent.Kind.CHOP,Material.OAK_LOG,0,
                List.of(new org.bukkit.Location(world,0,0,0),new org.bukkit.Location(world,1,0,0)),"CustomTrees"));
        verify(quests).advance(miner,"mine","OAK_LOG",2);
        verify(quests).advance(miner,"break","OAK_LOG",2);
        verify(quests,never()).advance(any(),eq("harvest"),anyString(),anyInt());
    }

    @Test void placedBlocksDoNotFillMineObjectivesButStillCountAsBroken() {
        observe();
        var world = world();
        var ore = block(world,Material.IRON_ORE,4);
        placed.mark(ore);
        stages.fire(new BlockBreakEvent(ore,miner));
        verify(quests).advance(miner,"break","IRON_ORE",1);
        verify(quests,never()).advance(any(),eq("mine"),anyString(),anyInt());
        // the mark is used up: the next ore at this place is natural again
        stages.fire(new BlockBreakEvent(ore,miner));
        verify(quests).advance(miner,"mine","IRON_ORE",1);
        // one placed log in a felled tree is left out
        placed.mark(block(world,Material.OAK_LOG,0));
        stages.fire(new GatherEvent(miner,GatherEvent.Kind.CHOP,Material.OAK_LOG,0,
                List.of(new org.bukkit.Location(world,0,0,0),new org.bukkit.Location(world,1,0,0)),"CustomTrees"));
        verify(quests).advance(miner,"mine","OAK_LOG",1);
    }

    @Test void harvestedCropsAreRipeSoAPlantedSeedCountsAndPickedFruitIsOnlyHarvest() {
        observe();
        var world = world();
        placed.mark(block(world,Material.WHEAT,0));
        stages.fire(new GatherEvent(miner,GatherEvent.Kind.HARVEST,Material.WHEAT,0,List.of(new org.bukkit.Location(world,0,0,0)),"VystormFarms"));
        verify(quests).advance(miner,"mine","WHEAT",1);
        verify(quests).advance(miner,"harvest","WHEAT",1);
        stages.fire(new GatherEvent(miner,GatherEvent.Kind.HARVEST,Material.APPLE,3,List.of(),"CustomTrees"));
        verify(quests).advance(miner,"harvest","APPLE",3);
        verify(quests,never()).advance(any(),eq("break"),eq("APPLE"),anyInt());
    }
}
