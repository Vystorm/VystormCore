package Vystorm.vystorm_core.quest;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.*;
import java.nio.file.Path;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import Vystorm.vystorm_core.quest.internal.QuestService;

class QuestTurnInTest {
    @TempDir Path directory;

    @Test void turnInRollsBackOnWriteFailureAndConsumesOnlyMatchingStorageItemsOnce() {
        var fail = new AtomicBoolean();
        var files = new AtomicFilesInterface() {
            @Override public void write(Path file,FileConfiguration data) throws IOException {
                if (fail.get()) throw new IOException("injected write failure");
                AtomicFilesInterface.super.write(file,data);
            }
        };
        var awards = new ArrayList<String>();
        var service = new QuestService(directory,files,(p,q) -> awards.add(q.id()),e -> {});
        var quest = new Quest("test:food","Food",List.of(new Quest.Objective("deliver","WHEAT",2)),Quest.Kind.ONCE,"",0,Quest.Reward.EMPTY);
        service.register(mock(Plugin.class),quest);
        var p = mock(Player.class);
        when(p.getUniqueId()).thenReturn(UUID.randomUUID());
        var inventory = mock(PlayerInventory.class);
        when(p.getInventory()).thenReturn(inventory);
        var wheat = mock(ItemStack.class);
        when(wheat.getType()).thenReturn(Material.WHEAT);
        when(wheat.getAmount()).thenReturn(2);
        var stone = mock(ItemStack.class);
        when(stone.getType()).thenReturn(Material.STONE);
        ItemStack[] contents = {stone,wheat};
        when(inventory.getStorageContents()).thenAnswer(call -> contents.clone());
        doAnswer(call -> { System.arraycopy(call.getArgument(0),0,contents,0,2); return null; })
                .when(inventory).setStorageContents(any(ItemStack[].class));
        service.accept(p,quest.id());
        fail.set(true);
        assertThrows(UncheckedIOException.class,() -> service.turnIn(p,quest.id(),0));
        assertArrayEquals(new ItemStack[]{stone,wheat},contents);
        assertTrue(awards.isEmpty());
        fail.set(false);
        assertEquals(2,service.turnIn(p,quest.id(),0));
        assertArrayEquals(new ItemStack[]{stone,null},contents);
        assertEquals(0,service.turnIn(p,quest.id(),0));
        assertEquals(List.of(quest.id()),awards);
    }
}
