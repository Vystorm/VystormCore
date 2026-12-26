package Vystorm.vystorm_core._coreMethods.eventRegulator;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 0.91.0: one side-effect-free "may this player do that here?" probe for every plugin ({@code api.priority().probe()}). */
class ProtectionProbeTest {
    private final EventStageTesting stages = EventStageTesting.detached();
    private final Plugin claims = EventStageTesting.plugin("Claims");
    private final Plugin feature = EventStageTesting.plugin("Feature");
    private final List<String> calls = new ArrayList<>();
    private final Player player = mock(Player.class);
    private final Block block = mock(Block.class);
    private ProtectionProbeInterface probe;

    @BeforeEach void setUp() {
        when(block.getType()).thenReturn(Material.STONE);
        probe = stages.priority().probe();
    }

    /** A feature handler in every stage but PROTECT: none of them may run for a probe. */
    private <E extends Event> void features(Class<E> type) {
        for (EventStage stage : EventStage.values())
            if (stage != EventStage.PROTECT) stages.handle(feature, type, stage, true, e -> calls.add(stage.name()));
    }

    @Test void givenNoProtection_whenProbingABreak_thenAllowedAndNoFeatureRuns() {
        features(BlockBreakEvent.class);
        stages.handle(claims, BlockBreakEvent.class, EventStage.PROTECT, e -> {
            calls.add("protect");
            assertTrue(probe.isProbe(e));
            assertEquals(ProtectionProbe.Kind.BREAK, ((ProtectionProbe) e).probeKind());
            assertFalse(e.isDropItems(), "a probe never drops anything");
            assertEquals(0, e.getExpToDrop());
        });
        assertTrue(probe.mayBreak(player, block));
        assertEquals(List.of("protect"), calls);
    }

    @Test void givenAClaimThatDenies_whenProbing_thenEachKindAnswersFalse() {
        stages.handle(claims, BlockBreakEvent.class, EventStage.PROTECT, e -> e.setCancelled(true));
        stages.handle(claims, BlockPlaceEvent.class, EventStage.PROTECT, e -> e.setBuild(false));
        stages.handle(claims, PlayerInteractEvent.class, EventStage.PROTECT, e -> e.setUseInteractedBlock(Event.Result.DENY));
        stages.handle(claims, PlayerInteractEntityEvent.class, EventStage.PROTECT, e -> e.setCancelled(true));
        BlockData data = mock(BlockData.class);
        when(data.getMaterial()).thenReturn(Material.OAK_PLANKS);
        assertFalse(probe.mayBreak(player, block));
        assertFalse(probe.mayPlace(player, block, Material.OAK_PLANKS));
        assertFalse(probe.mayPlace(player, block, data));
        assertFalse(probe.mayInteract(player, block));
        assertFalse(probe.mayInteract(player, mock(Entity.class)));
    }

    @Test void givenAllowedPlaceAndInteract_whenProbing_thenTrueAndFeaturesStayQuiet() {
        features(BlockPlaceEvent.class);
        features(PlayerInteractEvent.class);
        features(PlayerInteractEntityEvent.class);
        List<ProtectionProbe.Kind> kinds = new ArrayList<>();
        stages.handle(claims, BlockPlaceEvent.class, EventStage.PROTECT, e -> kinds.add(((ProtectionProbe) e).probeKind()));
        stages.handle(claims, PlayerInteractEvent.class, EventStage.PROTECT, e -> kinds.add(((ProtectionProbe) e).probeKind()));
        stages.handle(claims, PlayerInteractEntityEvent.class, EventStage.PROTECT, e -> kinds.add(((ProtectionProbe) e).probeKind()));
        assertTrue(probe.mayPlace(player, block, Material.STONE));
        assertTrue(probe.mayInteract(player, block));
        assertTrue(probe.mayInteract(player, mock(Entity.class)));
        assertEquals(List.of(ProtectionProbe.Kind.PLACE, ProtectionProbe.Kind.INTERACT_BLOCK, ProtectionProbe.Kind.INTERACT_ENTITY), kinds);
        assertEquals(List.of(), calls);
    }

    @Test void givenARealEvent_whenFired_thenEveryStageStillRuns() {
        features(BlockBreakEvent.class);
        BlockBreakEvent real = stages.fire(new BlockBreakEvent(block, player));
        assertFalse(probe.isProbe(real));
        assertEquals(List.of("PREPARE", "ADJUST", "ACT", "FINISH", "OBSERVE"), calls);
    }

    @Test void givenASealedProbe_whenSomeoneDeniesOrUncancelsLater_thenDenialCountsAndUncancelDoesNot() {
        List<Event> seen = new ArrayList<>();
        stages.handle(claims, BlockBreakEvent.class, EventStage.PROTECT, seen::add);
        assertTrue(probe.mayBreak(player, block));
        BlockBreakEvent sealed = (BlockBreakEvent) seen.getFirst();
        assertTrue(sealed.isCancelled(), "after the answer the probe is cancelled, so loggers that skip cancelled events never see it");
        assertTrue(((ProtectionProbe) sealed).allowed());
        sealed.setCancelled(false);
        assertTrue(sealed.isCancelled());
        sealed.setCancelled(true);
        assertFalse(((ProtectionProbe) sealed).allowed(), "a denial after the seal still counts");
    }

    @Test void givenMissingArguments_whenProbing_thenFalseWithoutAnEvent() {
        stages.handle(claims, BlockBreakEvent.class, EventStage.PROTECT, e -> calls.add("protect"));
        assertFalse(probe.mayBreak(null, block));
        assertFalse(probe.mayBreak(player, null));
        assertFalse(probe.mayPlace(player, block, (Material) null));
        assertEquals(List.of(), calls);
    }

    @Test void givenTheCapabilityAndDefault_whenAsked_thenTheyExist() {
        assertTrue(Vystorm.vystorm_core.CoreApi.has(Vystorm.vystorm_core.CoreApi.Capability.PROTECTION_PROBE));
        assertNotNull(new PriorityInterface() {
            @Override public void blockBreakEvent(BlockBreakEvent event) {}
            @Override public void blockPlaceEvent(BlockPlaceEvent event) {}
            @Override public void entityDamageListener(org.bukkit.event.entity.EntityDamageEvent event) {}
            @Override public void entityDeathListener(org.bukkit.event.entity.EntityDeathEvent event) {}
            @Override public void itemUseEvent(PlayerInteractEvent event) {}
            @Override public void changeItemEvent(org.bukkit.event.player.PlayerItemHeldEvent event) {}
            @Override public void itemDamageEvent(org.bukkit.event.player.PlayerItemDamageEvent event) {}
            @Override public void interactAtEntityEvent(org.bukkit.event.player.PlayerInteractAtEntityEvent event) {}
            @Override public void playerHarvestBlockEvent(org.bukkit.event.player.PlayerHarvestBlockEvent event) {}
            @Override public void run(java.util.ArrayList<String> keys, Player p) {}
            @Override public void run(java.util.ArrayList<String> keys, Block b) {}
            @Override public void run(java.util.ArrayList<String> keys, Entity e) {}
        }.probe());
    }
}
