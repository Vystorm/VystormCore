package Vystorm.vystorm_core.screen.menus;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.junit.jupiter.api.Test;

class ScreensBridgeTest {
    interface MenuView extends InventoryHolder {}
    static class BaseHolder implements MenuView { public Inventory getInventory() { return null; } }
    static final class ShopHolder extends BaseHolder {}

    @Test void givenHolder_whenChainBuilt_thenClassSuperclassesAndInterfacesWithoutBukkitHolder() {
        List<String> chain = ScreensBridge.chain(new ShopHolder());
        assertEquals(ShopHolder.class.getName(), chain.get(0));
        assertTrue(chain.contains(BaseHolder.class.getName()));
        assertTrue(chain.contains(MenuView.class.getName()), "SuperiorSkyblock2-like holders are found by their interface");
        assertFalse(chain.contains(InventoryHolder.class.getName()));
        assertEquals(List.of(), ScreensBridge.chain(null));
    }

    @Test void givenViewTitle_whenRead_thenPlainText() {
        InventoryView view = mock(InventoryView.class);
        when(view.title()).thenReturn(Component.text("Auction ").append(Component.text("House")));
        assertEquals("Auction House", ScreensBridge.plainTitle(view));
        assertEquals("", ScreensBridge.plainTitle(null));
    }
}
