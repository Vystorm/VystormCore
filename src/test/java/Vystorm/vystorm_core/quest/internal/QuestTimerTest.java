package Vystorm.vystorm_core.quest.internal;

import Vystorm.vystorm_core.quest.*;
import java.time.*;
import java.util.*;
import java.nio.file.Path;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class QuestTimerTest {
    @TempDir Path directory;

    @Test void offlineDeadlineFailsOrResetsBeforeNextSignal() {
        var owner = mock(Plugin.class);
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        var start = Instant.parse("2026-01-01T22:00:00Z");
        for (boolean reset : List.of(true,false)) {
            var service = new QuestService(directory,(p,q) -> {},e -> {});
            service.clock = Clock.fixed(start,ZoneOffset.UTC);
            var steps = List.of(new Quest.Objective("fish","*",2));
            var stage = new Quest.Stage("fish","","",false,steps,1,Quest.Conditions.NONE,10,reset,"",List.of(),Map.of(),Quest.Reward.EMPTY);
            var q = new Quest("test:time"+reset,"Time",steps,Quest.Kind.ONCE,"",0,Quest.Reward.EMPTY,1,List.of(stage));
            service.register(owner,q);
            assertTrue(service.accept(player,q.id()));
            service.advance(player,"fish","COD",1);
            var restarted = new QuestService(directory,(p,award) -> {},e -> {});
            restarted.register(owner,q);
            restarted.clock = Clock.fixed(start.plusSeconds(10),ZoneOffset.UTC);
            restarted.advance(player,"fish","COD",1);
            var state = restarted.state(player.getUniqueId(),q.id());
            assertEquals(reset ? QuestState.Status.ACCEPTED : QuestState.Status.FAILED,state.status());
            if (reset) {
                assertEquals(List.of(0),state.progress());
                assertEquals(start.getEpochSecond()+20,state.deadline());
            }
        }
    }
    @Test void conditionsGateSignalsAndNthObjectiveSelectsOutcome() {
        var service = new QuestService(directory,(p,q) -> {},e -> {});
        service.clock = Clock.fixed(Instant.parse("2026-01-01T23:00:00Z"),ZoneOffset.UTC);
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        var owner = mock(Plugin.class);
        var steps = List.of(new Quest.Objective("fish","*",1),new Quest.Objective("mine","*",1),new Quest.Objective("kill","*",1));
        var c = new Quest.Conditions("test.start",3,LocalTime.of(22,0),LocalTime.of(4,0),"harbor","test:pre");
        var a = new Quest.Stage("start","","",false,steps,2,c,0,false,"",List.of(),Map.of(1,"hill"),Quest.Reward.EMPTY);
        var b = new Quest.Stage("hill","","",false,steps,3,Quest.Conditions.NONE,0,false,"",List.of(),Map.of(),Quest.Reward.EMPTY);
        var q = new Quest("test:path","Path",steps,Quest.Kind.ONCE,"",0,Quest.Reward.EMPTY,1,List.of(a,b));
        service.register(owner,q);
        service.accept(player,q.id());
        when(player.hasPermission("test.start")).thenReturn(true);
        when(player.getLevel()).thenReturn(3);
        service.inRegion = (p,region) -> region.equals("harbor");
        service.advance(player,"fish","COD",1);
        assertEquals(List.of(0,0,0),service.state(player.getUniqueId(),q.id()).progress());
        var pre = new Quest("test:pre","Before",List.of(new Quest.Objective("custom","*",1)),Quest.Kind.ONCE,"",0,Quest.Reward.EMPTY);
        service.register(owner,pre);
        service.accept(player,pre.id());
        service.advance(player,"custom","done",1);
        when(player.hasPermission("test.start")).thenReturn(false);
        service.advance(player,"fish","COD",1);
        when(player.hasPermission("test.start")).thenReturn(true);
        when(player.getLevel()).thenReturn(2);
        service.advance(player,"fish","COD",1);
        when(player.getLevel()).thenReturn(3);
        service.inRegion = (p,region) -> false;
        service.advance(player,"fish","COD",1);
        service.inRegion = (p,region) -> true;
        service.clock = Clock.fixed(Instant.parse("2026-01-02T04:00:00Z"),ZoneOffset.UTC);
        service.advance(player,"fish","COD",1);
        assertEquals(List.of(0,0,0),service.state(player.getUniqueId(),q.id()).progress());
        service.clock = Clock.fixed(Instant.parse("2026-01-02T02:00:00Z"),ZoneOffset.UTC);
        service.advance(player,"fish","COD",1);
        service.advance(player,"mine","STONE",1);
        assertEquals("hill",service.state(player.getUniqueId(),q.id()).stageId());
    }

    @Test void fractionalTravelResumesFromRedoAfterRestart() {
        var player = mock(Player.class);
        var owner = mock(Plugin.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        var q = new Quest("test:road","Road",List.of(new Quest.Objective("travel","world",3)),Quest.Kind.ONCE,"",0,Quest.Reward.EMPTY);
        var service = new QuestService(directory,(p,award) -> {},e -> {});
        service.register(owner,q);
        service.accept(player,q.id());
        service.travel(player,"world",0.75);
        var fresh = new QuestService(directory,(p,award) -> {},e -> {});
        fresh.register(owner,q);
        fresh.travel(player,"world",0.5);
        assertEquals(List.of(1),fresh.state(player.getUniqueId(),q.id()).progress());
    }
}
