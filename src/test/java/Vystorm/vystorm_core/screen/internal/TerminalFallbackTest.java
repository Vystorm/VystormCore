package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core.screen.StorageTerminal;
import java.util.List;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TerminalFallbackTest {
    @Test void givenUnavailableTerminal_whenOpened_thenOnlyNativeCallback() {
        for (String gate : List.of("screens.enabled","screens.inventories","screens.player-inventory",
                "classic","pack","excluded","menu-off","packet-hook","runtime-refused")) {
            var owner = mock(Plugin.class);
            var core = mock(Plugin.class);
            var p = mock(Player.class);
            var config = new YamlConfiguration();
            var runtime = mock(ScreenRuntime.class);
            var packets = mock(ScreenPackets.class);
            var callbacks = mock(StorageTerminal.Actions.class);
            var service = new InventoryScreens(core,packets);
            when(p.getUniqueId()).thenReturn(UUID.randomUUID());
            when(owner.getName()).thenReturn("Store");
            when(owner.isEnabled()).thenReturn(true);
            when(p.isOnline()).thenReturn(true);
            when(core.getConfig()).thenReturn(config);
            when(runtime.classic(p)).thenReturn(gate.equals("classic"));
            when(runtime.usablePack(p)).thenReturn(!gate.equals("pack"));
            if (gate.equals("runtime-refused")) when(runtime.refusal(p)).thenReturn("screen.refused.dead");
            if (gate.startsWith("screens.")) config.set(gate,false);
            if (gate.equals("excluded")) config.set("screens.inventories-exclude",List.of("STORE"));
            if (gate.equals("menu-off")) config.set("screens.off",List.of("inventory:Store"));
            try (var runtimes = mockStatic(ScreenRuntime.class)) {
                runtimes.when(() -> ScreenRuntime.listed(anyList(),anyString(),anyList())).thenCallRealMethod();
                runtimes.when(ScreenRuntime::get).thenReturn(runtime);
                service.openTerminal(owner,p,new StorageTerminal(callbacks));
            }
            verify(callbacks,description(gate)).chest(p);
            assertNull(service.current(p),gate);
            verify(p,never()).openInventory(any(org.bukkit.inventory.Inventory.class));
            verify(packets,times(gate.equals("packet-hook") ? 1 : 0)).hide(p);
        }
    }

    @Test void givenHiddenTop_whenScreenRuntimeRefusesLate_thenReleaseAndOpenNative() {
        try (var f = new TerminalSessionTest.Fixture(null); var runtimes = mockStatic(ScreenRuntime.class)) {
            var runtime = mock(ScreenRuntime.class);
            runtimes.when(ScreenRuntime::get).thenReturn(runtime);
            when(runtime.open(same(f.owner),same(f.p),any(),isNull(),eq(false)))
                    .thenReturn(Vystorm.vystorm_core.screen.ScreenOpenResult.refused("off"));
            f.session.screen = null;
            f.session.start();
            verify(f.p).closeInventory();
            verify(f.actions).chest(f.p);
            assertTrue(f.service.terminalGrid(f.owner,f.p).isEmpty());
            f.session.chest();
            verify(f.actions,times(1)).chest(f.p);
        }
    }

    @Test void givenChestAndDelayedClose_whenReleased_thenOpenNativeOnce() {
        var owner = mock(Plugin.class);
        var p = mock(Player.class);
        var packets = mock(ScreenPackets.class);
        when(p.isOnline()).thenReturn(true);
        when(p.getUniqueId()).thenReturn(UUID.randomUUID());   // the terminal registry is concurrent (Folia): no null keys
        when(owner.isEnabled()).thenReturn(true);
        when(p.getOpenInventory()).thenReturn(mock(org.bukkit.inventory.InventoryView.class));
        var service = new InventoryScreens(owner,packets);
        var actions = mock(StorageTerminal.Actions.class);
        var spec = new StorageTerminal(actions);
        try (var bukkit = mockStatic(org.bukkit.Bukkit.class)) {
            var old = new TerminalSession(service,owner,p,spec,new TerminalSession.Navigation());
            var grid = mock(org.bukkit.inventory.Inventory.class);
            bukkit.when(() -> org.bukkit.Bukkit.createInventory(any(org.bukkit.inventory.InventoryHolder.class),eq(9))).thenReturn(grid);
            var current = new TerminalSession(service,owner,p,spec,new TerminalSession.Navigation());
            service.register(current);
            old.chest();
            verifyNoInteractions(actions);
            current.chest();
            current.physicalClose();
            current.chest();
            verify(actions).chest(p);
            verify(packets).show(p);
            assertNull(service.current(p));
        }
    }
}
