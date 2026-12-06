package Vystorm.vystorm_core.quest;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.*;
import java.nio.file.Path;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import Vystorm.vystorm_core.quest.internal.QuestService;

class QuestSettlementTest {
    @TempDir Path directory;

    @Test void declinedMoneySurvivesRestartAndSuccessfulDepositIsFinal() {
        var service = new QuestService(directory,(p,q) -> {},e -> {});
        UUID uuid = UUID.randomUUID();
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(uuid);
        var q = new Quest("test:treasure","Treasure",List.of(new Quest.Objective("custom","chest",1)),Quest.Kind.ONCE,"",0,
                new Quest.Reward(0,12.5,Map.of(),List.of()));
        service.register(mock(Plugin.class),q);
        assertTrue(service.accept(player,q.id()));
        service.advance(player,"custom","chest",1);
        service.settleMoney(uuid,amount -> false);
        var loaded = new QuestService(directory,(p,quest) -> {},e -> {});
        List<Double> paid = new ArrayList<>();
        loaded.settleMoney(uuid,paid::add);
        loaded.settleMoney(uuid,paid::add);
        assertEquals(List.of(12.5),paid);
    }

    @Test void customTypesAreOwnedAndStopCreditingWhenReleased() {
        var service = new QuestService(directory,(p,q) -> {},e -> {});
        var provider = mock(Plugin.class);
        var catalog = mock(Plugin.class);
        var player = mock(Player.class);
        UUID id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        var quest = new Quest("test:puzzle","Puzzle",List.of(new Quest.Objective("temple:rune","sun",3)),Quest.Kind.ONCE,"",0,Quest.Reward.EMPTY);
        service.register(catalog,quest);
        service.registerType(provider,"temple:rune");
        assertThrows(IllegalArgumentException.class,() -> service.registerType(catalog,"temple:rune"));
        assertTrue(service.accept(player,quest.id()));
        service.advance(player,"temple:rune","sun",1);
        service.release(provider);
        service.advance(player,"temple:rune","sun",1);
        assertEquals(List.of(1),service.state(id,quest.id()).progress());
    }
}
