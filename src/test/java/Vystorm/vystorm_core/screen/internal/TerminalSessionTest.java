package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core.screen.StorageTerminal;
import Vystorm.vystorm_core.screen.ScreenInput;
import Vystorm.vystorm_core.screen.ScreenLayout;
import Vystorm.vystorm_core.screen.ScreenProfile;
import java.util.List;
import java.util.function.IntConsumer;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class TerminalSessionTest {
    /** A real session and inventory service over mocked server endpoints. */
    static final class Fixture implements AutoCloseable {
        final Player p = mock(Player.class);
        final org.bukkit.plugin.Plugin owner = mock(org.bukkit.plugin.Plugin.class);
        final org.bukkit.inventory.Inventory grid = mock(org.bukkit.inventory.Inventory.class);
        final org.bukkit.inventory.InventoryView view = mock(org.bukkit.inventory.InventoryView.class);
        final org.bukkit.inventory.PlayerInventory bottom = mock(org.bukkit.inventory.PlayerInventory.class);
        final StorageTerminal.Actions actions = mock(StorageTerminal.Actions.class);
        final InventoryScreens service = new InventoryScreens(owner,mock(ScreenPackets.class));
        final Vystorm.vystorm_core.screen.ScreenSession screen = mock(Vystorm.vystorm_core.screen.ScreenSession.class);
        final ItemStack icon = mock(ItemStack.class);
        final org.mockito.MockedStatic<org.bukkit.Bukkit> bukkit = mockStatic(org.bukkit.Bukkit.class);
        final org.mockito.MockedStatic<ScreenProfiles> profiles = mockStatic(ScreenProfiles.class);
        final org.mockito.MockedStatic<Vystorm.vystorm_core.lang.Localization> languages = mockStatic(Vystorm.vystorm_core.lang.Localization.class);
        final TerminalSession session;
        Fixture(Vystorm.vystorm_core.screen.TerminalCrafting crafting) {
            when(owner.isEnabled()).thenReturn(true);
            when(p.isOnline()).thenReturn(true);
            when(p.getUniqueId()).thenReturn(java.util.UUID.randomUUID());   // the terminal registry is concurrent (Folia): no null keys
            when(p.getOpenInventory()).thenReturn(view);
            when(view.getTopInventory()).thenReturn(grid);
            when(p.getInventory()).thenReturn(bottom);
            when(p.getPersistentDataContainer()).thenReturn(mock(org.bukkit.persistence.PersistentDataContainer.class,RETURNS_DEEP_STUBS));
            when(p.getPersistentDataContainer().getOrDefault(any(),eq(org.bukkit.persistence.PersistentDataType.BYTE),eq((byte)0))).thenReturn((byte)0);
            bukkit.when(() -> org.bukkit.Bukkit.createInventory(any(org.bukkit.inventory.InventoryHolder.class),eq(9))).thenReturn(grid);
            profiles.when(() -> ScreenProfiles.load(p)).thenReturn(Vystorm.vystorm_core.screen.ScreenProfile.DEFAULT);
            var localization = mock(Vystorm.vystorm_core.lang.Localization.class,RETURNS_DEEP_STUBS);
            languages.when(Vystorm.vystorm_core.lang.Localization::get).thenReturn(localization);
            when(localization.language(p)).thenReturn("en");
            when(icon.clone()).thenReturn(icon);
            when(icon.getMaxStackSize()).thenReturn(64);
            var entries = java.util.stream.IntStream.range(0,153).mapToObj(n -> new StorageTerminal.Entry(
                    "k"+n,icon,Component.text("Ore "+n),153-n,"ALL",List.of())).toList();
            var sides = java.util.stream.IntStream.range(0,8).mapToObj(n -> new StorageTerminal.Side("s"+n,icon,Component.text(n))).toList();
            var capacity = new StorageTerminal.Capacity(Component.text("Weight"),2134,23040,"2134","23040");
            when(actions.stock(p)).thenReturn(new StorageTerminal.Stock(Component.text("Store"),entries,List.of("ALL"),capacity,sides));
            session = new TerminalSession(service,owner,p,new StorageTerminal(actions,crafting),new TerminalSession.Navigation());
            service.register(session);
            session.view = view;
            session.screen = screen;
            when(screen.isOpen()).thenReturn(true);
            when(grid.getSize()).thenReturn(9);
            session.refresh();
        }
        void click(String id) { session.handle(screen,new Vystorm.vystorm_core.screen.ScreenInput.Click(id,0,0,false)); }
        void clickAt(double x, double y) {
            var layouts = org.mockito.ArgumentCaptor.forClass(ScreenLayout.class);
            verify(screen,atLeastOnce()).setLayout(layouts.capture());
            var layout = layouts.getValue();
            double u = x-layout.width()/2, v = layout.height()/2-y;
            String id = layout.hit(u,v).orElseThrow().id();
            session.handle(screen,new ScreenInput.Click(id,u,v,false));
        }
        void hover(String id) { session.handle(screen,new Vystorm.vystorm_core.screen.ScreenInput.Hover(id)); }
        void wheel(int delta) { session.handle(screen,new Vystorm.vystorm_core.screen.ScreenInput.Scroll(delta)); }
        public void close() { languages.close(); profiles.close(); bukkit.close(); }
    }

    @Test void givenEntryLore_whenHovered_thenSeparateOnlyPresentDetails() {
        var title = Component.text("Apple × 8");
        List<Component> lore = List.of(Component.text("1 WU each"), Component.empty(), Component.text("Weight (WU) 8"), Component.text("Deep storage"));
        assertEquals("Apple × 8 · 1 WU each · Weight (WU) 8 · Deep storage",
                InventoryScreenLayout.plain(TerminalSession.entryHint(title, lore)));
        assertSame(title, TerminalSession.entryHint(title, List.of()));
    }

    @Test void givenWholeWeights_whenRendered_thenValueEndsAtLastDigit() {
        try (Fixture f = new Fixture(null)) {
            var layouts = org.mockito.ArgumentCaptor.forClass(ScreenLayout.class);
            verify(f.screen).setLayout(layouts.capture());
            var value = layouts.getValue().widgets().stream().filter(w -> w.id().equals("capacity-value")).findFirst().orElseThrow();
            // 2026-12-02: plain numbers >= 1000 are shortened like tile counts so label and value fit at 1 px per texel
            Object text = value.text();
            String shown = text instanceof net.kyori.adventure.text.Component c ? InventoryScreenLayout.plain(c) : String.valueOf(text);
            org.junit.jupiter.api.Assertions.assertTrue(shown.matches("2[.,]1k / 23k"), shown);
            assertEquals(Vystorm.vystorm_core.screen.ScreenWidget.Align.END, value.align());
        }
    }

    @Test void givenExplicitChildColors_whenHovered_thenAllTextUsesDarkInk() {
        var gold = net.kyori.adventure.text.format.TextColor.color(0xE3B04B);
        var label = Component.text("Next").append(Component.text(" →", gold));
        var hover = TerminalLayout.hoverText(label);
        assertEquals(0x11141A, hover.color().value());
        assertEquals(hover.color(), hover.children().getFirst().color());
        assertEquals(gold, label.children().getFirst().color());
    }

    @Test void givenPointerMotionAndPaging_whenInputArrives_thenScopeRedrawAndWheel() {
        try (Fixture f = new Fixture(null)) {
            clearInvocations(f.actions,f.screen);
            f.hover("stock-0");
            verify(f.screen).setText(eq("hint"),any());
            verify(f.screen,never()).setLayout(any());
            verifyNoInteractions(f.actions);
            f.wheel(1);
            assertEquals(1,f.session.nav.offset);
            f.hover(null);
            f.wheel(1);
            assertEquals(1,f.session.nav.offset);
            f.click("next");
            f.click("action-6");
            f.click("action-7");
            verify(f.actions).side(f.p,"s6");
            verify(f.actions).side(f.p,"s7");
        }
    }

    @Test void givenStockTrack_whenClickedAroundThumb_thenPageAndClamp() {
        try (Fixture f = new Fixture(null)) {
            var track = TerminalLayout.frame(ScreenProfile.DEFAULT,false).scrollbar();
            double x = track.x()+track.w()/2;
            double top = track.y()+track.h()*.01, bottom = track.y()+track.h()*.99;
            for (int expected : List.of(5,10,12,12)) {
                f.clickAt(x,bottom);
                assertEquals(expected,f.session.nav.offset);
            }
            for (int expected : List.of(7,2,0,0)) {
                f.clickAt(x,top);
                assertEquals(expected,f.session.nav.offset);
            }
        }
    }

    @Test void givenArrowCornerPixels_whenClicked_thenStepOneRow() {
        try (Fixture f = new Fixture(null)) {
            var frame = TerminalLayout.frame(ScreenProfile.DEFAULT,false);
            var track = frame.scrollbar();
            double tile = frame.stockCell(0).w();
            double center = track.x()+track.w()/2;
            double inset = ScreenProfile.DEFAULT.viewHeight()/720/2;
            for (double x : List.of(center-tile/2+inset,center+tile/2-inset)) {
                for (double y : List.of(inset,tile-inset)) {
                    f.clickAt(x,frame.stock().y()+frame.stock().h()-tile+y);
                    assertEquals(1,f.session.nav.offset);
                    f.clickAt(x,frame.stock().y()+y);
                    assertEquals(0,f.session.nav.offset);
                }
            }
        }
    }

    @Test void givenPendingMove_whenReplaced_thenLateCompletionCannotRefreshSuccessor() {
        try (Fixture f = new Fixture(null)) {
            f.click("stock-0");
            f.click("stock-1");
            var callback = org.mockito.ArgumentCaptor.forClass(IntConsumer.class);
            verify(f.actions).withdraw(eq(f.p),eq("k0"),eq(64),eq(false),callback.capture());
            verify(f.actions,never()).withdraw(eq(f.p),eq("k1"),anyInt(),anyBoolean(),any());
            verify(f.screen, atLeastOnce()).setText(eq("hint"), any());
            clearInvocations(f.screen);
            callback.getValue().accept(0);
            verify(f.screen, atLeastOnce()).setText(eq("hint"), any());
            f.click("stock-1");
            verify(f.actions).withdraw(eq(f.p),eq("k1"),eq(64),eq(false),callback.capture());
            f.service.release(f.session);
            clearInvocations(f.actions,f.screen);
            callback.getValue().accept(1);
            verifyNoInteractions(f.actions,f.screen);
        }
    }

    @Test void givenSubmittedSearch_whenViewSurvives_thenKeepGridAndResetStockOffset() {
        try (Fixture f = new Fixture(null);
             var prompts = mockStatic(Vystorm.vystorm_core.panel.internal.ScreenTextPrompt.class);
             var runtimes = mockStatic(ScreenRuntime.class)) {
            var runtime = mock(ScreenRuntime.class);
            runtimes.when(ScreenRuntime::get).thenReturn(runtime);
            when(f.owner.getConfig()).thenReturn(new org.bukkit.configuration.file.YamlConfiguration());
            f.session.nav.offset=1;
            f.click("search");
            assertSame(f.session,f.service.current(f.p));
            f.click("stock-0");
            verify(f.actions,never()).withdraw(any(),anyString(),anyInt(),anyBoolean(),any());
            var submit = org.mockito.ArgumentCaptor.forClass(java.util.function.Consumer.class);
            prompts.verify(() -> Vystorm.vystorm_core.panel.internal.ScreenTextPrompt.open(eq(f.owner),eq(f.p),any(),any(),eq(""),eq(256),submit.capture(),any()));
            submit.getValue().accept("iron");
            assertSame(f.grid,f.service.terminalGrid(f.owner,f.p).orElseThrow());
            assertEquals("iron",f.session.nav.query);
            assertEquals(0,f.session.nav.offset);
        }
    }

    @Test void givenShiftHotbar_whenListenerCancelsOrReplacesView_thenGuardProviderDeposit() {
        try (Fixture f = new Fixture(null)) {
            var server = mock(org.bukkit.plugin.PluginManager.class);
            f.bukkit.when(org.bukkit.Bukkit::getPluginManager).thenReturn(server);
            when(f.p.isSneaking()).thenReturn(true);
            when(f.view.getPlayer()).thenReturn(f.p);
            var stack = mock(ItemStack.class);
            when(stack.getAmount()).thenReturn(23);
            when(stack.clone()).thenReturn(stack);
            when(stack.isSimilar(stack)).thenReturn(true);
            when(f.bottom.getItem(0)).thenReturn(stack);
            doAnswer(call -> {
                var event = (org.bukkit.event.inventory.InventoryClickEvent)call.getArgument(0);
                assertSame(f.session.synthetic,event);
                event.setCancelled(true);
                return null;
            }).when(server).callEvent(any());
            f.session.slot(36);
            verify(f.actions,never()).deposit(any(),anyInt(),anyInt(),any());
            doNothing().when(server).callEvent(any());
            f.session.slot(36);
            verify(f.actions).deposit(eq(f.p),eq(0),eq(23),any());
            assertNull(f.session.synthetic);
            clearInvocations(f.actions);
            doAnswer(call -> { f.service.release(f.session); return null; }).when(server).callEvent(any());
            f.session.slot(36);
            verifyNoInteractions(f.actions);
        }
    }

    @Test void givenEmptyCursor_whenClicking_thenRouteRenderedKey() {
        var actions = mock(StorageTerminal.Actions.class);
        Player p = mock(Player.class);
        ItemStack icon = mock(ItemStack.class);
        when(icon.clone()).thenReturn(icon);
        when(icon.getMaxStackSize()).thenReturn(64);
        var e = new StorageTerminal.Entry("ore", icon, Component.text("Ore"), 2, "ALL", List.of());
        IntConsumer done = ignored -> {};
        TerminalSession.stockClick(actions,p,e,false,done);
        TerminalSession.stockClick(actions,p,e,true,done);
        when(p.isSneaking()).thenReturn(true);
        TerminalSession.stockClick(actions,p,e,false,done);
        TerminalSession.stockClick(actions,p,e,true,done);
        verify(actions).withdraw(p,"ore",64,false,done);
        verify(actions).withdraw(p,"ore",1,false,done);
        verify(actions).withdraw(p,"ore",64,true,done);
        verify(actions).entryAction(p,"ore");
    }

    @Test void givenCarriedItem_whenClickingEmptyTile_thenProviderOwnsBothEndpoints() {
        var actions = mock(StorageTerminal.Actions.class);
        Player p = mock(Player.class);
        ItemStack cursor = mock(ItemStack.class);
        when(p.getItemOnCursor()).thenReturn(cursor);
        when(cursor.getAmount()).thenReturn(17);
        IntConsumer done = ignored -> {};
        TerminalSession.stockClick(actions,p,null,false,done);
        TerminalSession.stockClick(actions,p,null,true,done);
        verify(actions).deposit(p,-1,17,done);
        verify(actions).deposit(p,-1,1,done);
        verify(p,never()).setItemOnCursor(any());
    }
}
