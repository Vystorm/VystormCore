package Vystorm.vystorm_core.quest;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.*;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import Vystorm.vystorm_core.quest.internal.QuestService;

class QuestServiceTest {
    @TempDir Path directory;

    @Test void progressSurvivesReopeningAndCompletionPaysOnce() {
        var owner = mock(Plugin.class);
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        var quest = new Quest("test:stone", "Stone", List.of(new Quest.Objective("break", "STONE", 3)),
                Quest.Kind.ONCE, "", 0, Quest.Reward.EMPTY);
        var payouts = new ArrayList<String>();
        var service = new QuestService(directory, (p, q) -> payouts.add(q.id()), e -> {});
        service.register(owner, quest);
        assertTrue(service.accept(player, quest.id()));
        service.advance(player, "break", "STONE", 2);
        service = new QuestService(directory, (p, q) -> payouts.add(q.id()), e -> {});
        service.register(owner, quest);
        assertEquals(2, service.state(player.getUniqueId(), quest.id()).progress().get(0));
        service.advance(player, "break", "STONE", 4);
        service.advance(player, "break", "STONE", 4);
        assertEquals(List.of(quest.id()), payouts);
        assertFalse(service.accept(player, quest.id()));
    }
}
