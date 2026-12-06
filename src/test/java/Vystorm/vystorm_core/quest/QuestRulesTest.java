package Vystorm.vystorm_core.quest;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.*;
import java.time.*;
import java.nio.file.Path;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import Vystorm.vystorm_core.quest.internal.QuestService;

class QuestRulesTest {
    @TempDir Path directory;
    private final Plugin owner = mock(Plugin.class);
    private final Player player = mock(Player.class);
    private final UUID uuid = UUID.randomUUID();

    private QuestService service() {
        when(player.getUniqueId()).thenReturn(uuid);
        return new QuestService(directory,(p,q) -> {},event -> {});
    }
    private Quest quest(String id,Quest.Kind kind,String prerequisite) {
        return new Quest("test:"+id,id,List.of(new Quest.Objective("custom",id,1)),kind,prerequisite,60,Quest.Reward.EMPTY);
    }
    @Test void dailyRerollPreservesSlotsAcrossCompletionAndRestart() {
        var service = service();
        var rules = new QuestRules(5,1,1,false,ZoneOffset.UTC,LocalTime.MIDNIGHT,true,false);
        service.configure(rules);
        var pool = List.of(quest("a",Quest.Kind.DAILY,""),quest("b",Quest.Kind.DAILY,""));
        pool.forEach(q -> service.register(owner,q));
        var first = pool.stream().filter(q -> service.state(uuid,q.id()).status() == QuestState.Status.OFFERED).findFirst().orElseThrow();
        assertTrue(service.accept(player,first.id()));
        service.advance(player,"custom",first.title(),1);
        assertTrue(service.reroll(player));
        var reopened = service();
        reopened.configure(rules);
        pool.forEach(q -> reopened.register(owner,q));
        assertFalse(reopened.reroll(player));
        assertTrue(pool.stream().noneMatch(q -> reopened.accept(player,q.id())));
    }
    @Test void boardObjectivesRequireAnInventoryTurnIn() {
        var service = service();
        var q = new Quest("test:delivery","Delivery",List.of(new Quest.Objective("deliver","WHEAT",3)),
                Quest.Kind.ONCE,"",0,Quest.Reward.EMPTY);
        service.register(owner,q);
        service.accept(player,q.id());
        service.advance(player,"deliver","WHEAT",100);
        assertEquals(QuestState.Status.ACCEPTED,service.state(uuid,q.id()).status());
    }
    @Test void chainsLimitsTrackingCooldownAndProviderRemoval() {
        var service = service();
        service.configure(new QuestRules(1,1,1,true,ZoneOffset.UTC,LocalTime.NOON,false,false));
        var first = quest("first",Quest.Kind.ONCE,"");
        var second = quest("second",Quest.Kind.REPEATABLE,first.id());
        var other = quest("other",Quest.Kind.ONCE,"");
        for (var q : List.of(first,second,other)) service.register(owner,q);
        assertFalse(service.accept(player,second.id()));
        assertTrue(service.accept(player,first.id()));
        assertEquals(first.id(),service.tracked(uuid));
        assertFalse(service.accept(player,other.id()));
        assertTrue(service.abandon(player,first.id()));
        assertEquals("",service.tracked(uuid));
        assertTrue(service.accept(player,first.id()));
        service.advance(player,"custom","first",1);
        assertTrue(service.accept(player,second.id()));
        service.advance(player,"custom","second",1);
        assertEquals(QuestState.Status.COOLDOWN,service.state(uuid,second.id()).status());
        service.release(owner);
        assertTrue(service.definitions().isEmpty());
    }
    @Test void weeklyBoundaryUsesLocalResetOnMondayAcrossDaylightSaving() {
        var rules = new QuestRules(1,1,1,true,ZoneId.of("Europe/Vienna"),LocalTime.of(4,0),true,false);
        assertEquals(LocalDate.of(2026,3,23),rules.period(Instant.parse("2026-03-30T01:59:59Z"),Quest.Kind.WEEKLY));
        assertEquals(LocalDate.of(2026,3,30),rules.period(Instant.parse("2026-03-30T02:00:00Z"),Quest.Kind.WEEKLY));
    }
}
