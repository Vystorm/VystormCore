package Vystorm.vystorm_core.quest.internal;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.quest.Quest;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.*;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class QuestPlayerRewardsTest {
    @Test void playerSaveReceiptPreventsDoubleExperienceAfterLostAcknowledgement() {
        var owner = mock(Plugin.class);
        when(owner.getName()).thenReturn("core");
        when(owner.namespace()).thenReturn("core");
        var api = mock(API.class,RETURNS_DEEP_STUBS);
        var player = mock(Player.class);
        var container = mock(PersistentDataContainer.class);
        when(player.getPersistentDataContainer()).thenReturn(container);
        var receipt = new AtomicReference<String>();
        when(container.get(any(NamespacedKey.class),eq(PersistentDataType.STRING))).thenAnswer(call -> receipt.get());
        doAnswer(call -> { receipt.set(call.getArgument(2)); return null; })
                .when(container).set(any(NamespacedKey.class),eq(PersistentDataType.STRING),anyString());
        var award = new Quest.Reward(7,0,Map.of(),List.of());
        new QuestPlayerRewards(owner,api).deliver(player,"same-entitlement",award);
        assertTrue(new QuestPlayerRewards(owner,api).deliver(player,"same-entitlement",award));
        verify(api.player(),times(1)).giveExperience(player,7);
        verify(player,times(2)).saveData();
    }
}
