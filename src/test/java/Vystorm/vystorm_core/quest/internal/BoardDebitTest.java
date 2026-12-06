package Vystorm.vystorm_core.quest.internal;

import Vystorm.vystorm_core.quest.*;
import Vystorm.vystorm_core.compat.ItemCompat;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;
import org.bukkit.persistence.*;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BoardDebitTest {
    @TempDir Path directory;

    @Test void restartAfterBoardChargeBeforeAcknowledgementDoesNotTakeOrCreditTwice() {
        var owner = mock(Plugin.class);
        when(owner.getName()).thenReturn("core");
        when(owner.namespace()).thenReturn("core");
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        var inventory = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(inventory);
        var wheat = mock(ItemStack.class);
        when(wheat.getType()).thenReturn(Material.WHEAT);
        when(wheat.getAmount()).thenReturn(1);
        ItemStack[] actual = {wheat};
        when(inventory.getStorageContents()).thenAnswer(call -> actual.clone());
        doAnswer(call -> { actual[0] = ((ItemStack[])call.getArgument(0))[0]; return null; })
                .when(inventory).setStorageContents(any(ItemStack[].class));
        var container = mock(PersistentDataContainer.class);
        when(player.getPersistentDataContainer()).thenReturn(container);
        var receipt = new AtomicReference<String>();
        when(container.get(any(NamespacedKey.class),eq(PersistentDataType.STRING))).thenAnswer(call -> receipt.get());
        doAnswer(call -> { receipt.set(call.getArgument(2)); return null; })
                .when(container).set(any(NamespacedKey.class),eq(PersistentDataType.STRING),anyString());
        var saves = new AtomicInteger();
        doAnswer(call -> {
            if (saves.incrementAndGet() == 2) throw new IllegalStateException("lost player-save acknowledgement");
            return null;
        }).when(player).saveData();
        try (var codec = mockStatic(ItemCompat.class)) {
            codec.when(() -> ItemCompat.serialize(any(ItemStack[].class))).thenAnswer(call ->
                    new byte[]{(byte)(((ItemStack[])call.getArgument(0))[0] == null ? 0 : 1)});
            codec.when(() -> ItemCompat.deserialize(any(byte[].class))).thenAnswer(call ->
                    new ItemStack[]{((byte[])call.getArgument(0))[0] == 0 ? null : wheat});
            var awards = new ArrayList<String>();
            var q = new Quest("test:wheat","Wheat",List.of(new Quest.Objective("deliver","WHEAT",1)),
                    Quest.Kind.ONCE,"",0,Quest.Reward.EMPTY);
            var service = new QuestService(directory,(p,award) -> awards.add(award.id()),e -> {});
            service.register(owner,q);
            service.boardDebit = new BoardInventoryDebit(owner);
            service.accept(player,q.id());
            assertThrows(IllegalStateException.class,() -> service.turnIn(player,q.id(),0));
            assertNull(actual[0]);
            assertTrue(awards.isEmpty());
            var fresh = new QuestService(directory,(p,award) -> awards.add(award.id()),e -> {});
            fresh.register(owner,q);
            fresh.boardDebit = new BoardInventoryDebit(owner);
            fresh.tick(player);
            assertEquals(0,fresh.turnIn(player,q.id(),0));
            assertEquals(List.of(q.id()),awards);
            verify(inventory,times(1)).setStorageContents(any(ItemStack[].class));
        }
    }
}
