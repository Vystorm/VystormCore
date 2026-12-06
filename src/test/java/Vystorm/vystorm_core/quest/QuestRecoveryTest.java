package Vystorm.vystorm_core.quest;

import Vystorm.vystorm_core.quest.internal.QuestService;
import java.nio.file.*;
import java.util.*;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class QuestRecoveryTest {
    @TempDir Path directory;
    final Player player = mock(Player.class);
    final Plugin owner = mock(Plugin.class);
    final UUID id = UUID.randomUUID();
    final List<String> rewards = new ArrayList<>();
    QuestService open(Quest q) {
        when(player.getUniqueId()).thenReturn(id);
        var service = new QuestService(directory,(p,quest) -> rewards.add(quest.id()),e -> {});
        service.register(owner,q);
        return service;
    }
    Quest.Stage stage(String id,String type,int amount,List<String> choices) {
        return new Quest.Stage(id,id,"",false,List.of(new Quest.Objective(type,"*",amount)),1,
                Quest.Conditions.NONE,0,false,"",choices,Map.of(),Quest.Reward.EMPTY);
    }
    Quest quest(int version,Quest.Stage... stages) {
        return new Quest("test:path","Path",stages[0].objectives(),Quest.Kind.ONCE,"",0,
                Quest.Reward.EMPTY,version,List.of(stages));
    }
    @Test void travelSurvivesCrashBeforeCheckpointAndChoiceSurvivesReload() throws Exception {
        var q = quest(1,stage("road","travel",3,List.of("mine","fish")),stage("mine","mine",1,List.of()),stage("fish","fish",1,List.of()));
        var s = open(q);
        s.accept(player,q.id());
        s.advance(player,"travel","world",2);
        Files.deleteIfExists(directory.resolve(id+".yml"));
        s = open(q);
        assertEquals(List.of(2),s.state(id,q.id()).progress());
        s.advance(player,"travel","world",1);
        s = open(q);
        assertFalse(s.choose(player,q.id(),"road","missing"));
        assertTrue(s.choose(player,q.id(),"road","fish"));
        assertFalse(s.choose(player,q.id(),"road","mine"));
        s.advance(player,"fish","COD",1);
        open(q).advance(player,"fish","COD",1);
        assertEquals(List.of(q.id()),rewards);
    }
    @Test void definitionChangeParksMissingStageAndRestoresById() {
        var road = stage("road","travel",3,List.of());
        var q = quest(1,road);
        var s = open(q);
        s.accept(player,q.id());
        s.advance(player,"travel","world",1);
        s.release(owner);
        assertEquals(List.of(q.id()),s.parked(id));
        s.register(owner,quest(2,stage("another","mine",3,List.of())));
        assertEquals(QuestState.Status.PARKED,s.state(id,q.id()).status());
        s.register(owner,quest(3,road));
        assertEquals(List.of(1),s.state(id,q.id()).progress());
        assertEquals(3,s.state(id,q.id()).version());
    }

    @Test void idempotentReceiverRecoversAfterApplyingBeforeReceipt() {
        var q = quest(1,stage("road","travel",1,List.of()));
        var s = open(q);
        when(owner.getName()).thenReturn("provider");
        Set<String> paid = new HashSet<>();
        s.rewardReceiver(owner,(p,token,award) -> {
            assertTrue(paid.add(token));
            throw new IllegalStateException("simulated crash before acknowledgement");
        });
        s.accept(player,q.id());
        assertThrows(IllegalStateException.class,() -> s.advance(player,"travel","world",1));
        var restarted = open(q);
        restarted.tick(player); // wait for the provider after reload
        var attempts = new ArrayList<String>();
        restarted.rewardReceiver(owner,(p,token,award) -> { attempts.add(token); paid.add(token); });
        restarted.tick(player);
        restarted.tick(player);
        assertEquals(1,attempts.size());
        assertEquals(Set.copyOf(attempts),paid);
        assertTrue(rewards.isEmpty());
    }
    @Test void ambiguousCommandIsRetainedAndRemainingRewardsResume() throws Exception {
        var step = stage("road","travel",1,List.of());
        var q = new Quest("test:path","Path",step.objectives(),Quest.Kind.ONCE,"",0,
                new Quest.Reward(0,0,Map.of(),List.of("first","second")),1,List.of(step));
        var calls = new ArrayList<String>();
        when(player.getUniqueId()).thenReturn(id);
        var s = new QuestService(directory,(p,award) -> {
            calls.addAll(award.reward().commands());
            throw new IllegalStateException("external effect applied");
        },e -> {});
        s.register(owner,q);
        s.accept(player,q.id());
        assertThrows(IllegalStateException.class,() -> s.advance(player,"travel","world",1));
        var restarted = new QuestService(directory,(p,award) -> calls.addAll(award.reward().commands()),e -> {});
        restarted.tick(player);
        restarted.tick(player);
        assertEquals(List.of("first","second"),calls);
        assertTrue(Files.readString(directory.resolve(id+".redo")).contains("in-flight"));
    }
    @Test void concurrentSignalsCountOnceEachAndStageRewardAndFinalRewardAreDistinct() throws Exception {
        var road = stage("road","travel",10,List.of());
        var stageReward = new Quest.Reward(4,0,Map.of(),List.of());
        var first = new Quest.Stage("road","","",false,road.objectives(),1,Quest.Conditions.NONE,
                0,false,"hill",List.of(),Map.of(),stageReward);
        var q = quest(1,first,stage("hill","mine",1,List.of()));
        var s = open(q);
        s.accept(player,q.id());
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(4)) {
            var signals = new ArrayList<java.util.concurrent.Future<?>>();
            for (int i = 0; i < 10; i++) signals.add(pool.submit(() -> s.advance(player,"travel","world",1)));
            for (var signal : signals) signal.get();
        }
        assertEquals("hill",s.state(id,q.id()).stageId());
        assertEquals(1,rewards.size());
        var fresh = open(q);
        fresh.advance(player,"mine","STONE",1);
        fresh.tick(player);
        assertEquals(2,rewards.size());
    }

    @Test void reducedRequirementCompletesMigratedStageWithoutAnotherSignal() {
        var q = quest(1,stage("road","travel",5,List.of()));
        var s = open(q);
        s.accept(player,q.id());
        s.advance(player,"travel","world",3);
        s.register(owner,quest(2,stage("road","travel",3,List.of())));
        s.tick(player);
        s.tick(player);
        assertEquals(QuestState.Status.COMPLETED,s.state(id,q.id()).status());
        assertEquals(List.of(q.id()),rewards);
    }
}
