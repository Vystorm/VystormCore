package Vystorm.vystorm_core.hub.internal;

import Vystorm.vystorm_core.hub.*;
import net.kyori.adventure.text.Component;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HubRegistryTest {
    final HubRegistry registry = new HubRegistry();
    final Plugin owner = mock(Plugin.class);
    HubRegistryTest() {
        when(owner.isEnabled()).thenReturn(true);
        when(owner.getName()).thenReturn("Example");
    }
    String tab(String id, int order, boolean visible) {
        return registry.tab(owner, new HubTab(id, Component.text(id), order, p -> visible, (c,p) -> {}));
    }
    @Test void tabsOrderedAndFilteredByVisibility() {
        var b = tab("b", 100, true);
        var a = tab("a", 0, true);
        tab("hidden", 2, false);
        assertEquals(List.of(a,b), registry.visible(null));
    }
    @Test void removeOnDisable() {
        tab("a", 0, true);
        registry.sidebar(owner, mock(HubSidebar.class));
        registry.removeAll(owner);
        assertTrue(registry.tabs().isEmpty());
        assertNull(registry.sidebar());
    }
    @Test void lastSidebarWins() {
        registry.sidebar(owner, mock(HubSidebar.class));
        var last = mock(HubSidebar.class);
        registry.sidebar(owner, last);
        assertSame(last, registry.sidebar());
    }
}
