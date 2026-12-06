package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core.hub.internal.HubScreen;
import Vystorm.vystorm_core.lang.*;
import Vystorm.vystorm_core.screen.*;
import net.kyori.adventure.text.Component;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HubInventoryLayoutTest {
    @Test void inventoryTabPlacesAllRealChestSlotTargetsBesideFiveEquipmentSlots() {
        var hub = mock(HubScreen.class);
        when(hub.inventoryTab()).thenReturn(true);
        when(hub.compact()).thenReturn(true);
        when(hub.vanillaSidebar()).thenReturn(true);
        when(hub.selectedLabel()).thenReturn(Component.text("Inventory"));
        var cell = new HubScreen.Cell(Component.text("Gear"),null,click -> {});
        for (int i=0; i<5; i++) when(hub.cell(i/2*9+i%2)).thenReturn(cell);
        var bottom = new ArrayList<InventoryScreenLayout.Slot>();
        for (int i=27; i<63; i++) bottom.add(new InventoryScreenLayout.Slot(i,null,Component.empty(),List.of(),0,false));
        try (var localized = mockStatic(Localization.class)) {
            var service = mock(Localization.class);
            localized.when(Localization::get).thenReturn(service);
            when(service.core()).thenReturn(mock(Lang.class, i -> Component.text("Menu")));
            var widgets = new HashMap<String,ScreenWidget>();
            HubInventoryLayout.draw(hub,null,ScreenProfile.DEFAULT,bottom,null).layout().widgets()
                    .forEach(w -> assertNull(widgets.put(w.id(),w)));
            var head = widgets.get("s0");
            var offhand = widgets.get("s18");
            assertEquals(head.u(),offhand.u());
            assertTrue(offhand.v() > head.v());
            for (int i=27; i<63; i++) {
                var target = widgets.get("s"+i);
                assertTrue(target.clickable());
                assertTrue(target.u() >= head.u()+head.width());
                assertTrue(target.v() >= head.v() && target.v() < offhand.v()+offhand.height());
            }
        }
    }
    @Test void givenPartialSidebarWhenMirroredThenAllSlotsHaveFramesAndOnlyProvidedSlotsAcceptClicks() {
        var icon = mock(org.bukkit.inventory.ItemStack.class);
        var side = new Vystorm.vystorm_core.hub.internal.SidebarView(null,List.of(
                new Vystorm.vystorm_core.hub.SidebarSlot("ring",Component.text("Ring"),null,icon),
                new Vystorm.vystorm_core.hub.SidebarSlot("amulet",Component.text("An exceptionally long amulet name"),null,null)));
        var out = new ArrayList<ScreenWidget>();
        InventoryScreenLayout.sidebar(out,new HashMap<>(),side,0,0,.4,.7);
        var widgets = new HashMap<String,ScreenWidget>();
        out.forEach(w -> widgets.put(w.id(),w));
        for (int i=0; i<12; i++) {
            assertEquals(ScreenWidget.Kind.FILL,widgets.get("equipment-"+i+"-frame").kind());
            assertEquals(i<2,widgets.get("equipment-"+i).clickable());
        }
        var image = widgets.get("equipment-0-icon");
        var ring = widgets.get("equipment-0-name");
        assertTrue(image.u()+image.width() <= ring.u());
        assertEquals(ScreenRuntime.fittedScale(ring,1,0,false,true),
                ScreenRuntime.fittedScale(widgets.get("equipment-1-name"),.01,0,false,true));
    }

    @Test void givenEmptySlotsAndAdjacentActionsWhenDrawnThenFramesAndUniformControlsFit() {
        var hub = mock(HubScreen.class);
        when(hub.width()).thenReturn(11);
        when(hub.height()).thenReturn(7);
        when(hub.selectedLabel()).thenReturn(Component.text("Storage"));
        for (int i = 0; i < 12; i++)
            when(hub.cell(i/2*9+i%2)).thenReturn(new HubScreen.Cell(Component.text(i%2==0 ? "Helmet" : "Ring"),null,c -> {}));
        var tabs = List.of("Gear", "Stats & Sets", "Storage", "Crafting");
        for (int i=0; i<tabs.size(); i++)
            when(hub.cell(2+i)).thenReturn(new HubScreen.Cell(Component.text(tabs.get(i)),null,c -> {}));
        when(hub.selectedSlot(4)).thenReturn(true);
        when(hub.bodyCell(0)).thenReturn(new HubScreen.Cell(null,null,null));
        when(hub.bodyCell(66)).thenReturn(new HubScreen.Cell(Component.text("Open terminal"),null,c -> {}));
        when(hub.bodyCell(67)).thenReturn(new HubScreen.Cell(Component.text("Search"),null,c -> {}));
        var bottom = new ArrayList<InventoryScreenLayout.Slot>();
        for (int i=0; i<36; i++) bottom.add(new InventoryScreenLayout.Slot(54+i,null,Component.empty(),List.of(),0,false));
        try (var localized = mockStatic(Localization.class)) {
            var service = mock(Localization.class);
            localized.when(Localization::get).thenReturn(service);
            when(service.core()).thenReturn(mock(Lang.class, i -> Component.text("Menu")));
            var layout = HubInventoryLayout.draw(hub,null,new ScreenProfile(1280./720,70,1),bottom,null).layout();
            var widgets = new HashMap<String, ScreenWidget>();
            layout.widgets().forEach(widget -> widgets.put(widget.id(), widget));
            for (int i=0; i<36; i++) assertTrue(widgets.containsKey("s"+(54+i)+"-frame"));
            assertTrue(widgets.containsKey("hub-body-0-frame"));
            assertFalse(widgets.get("hub-body-0").clickable());
            var tab = widgets.get("s2");
            assertTrue(tab.textHeight() > 0);
            double pixel = ScreenProfile.DEFAULT.screenViewHeight(true)/720;
            double step = pixel/ScreenRuntime.PIXEL;
            double tabScale = ScreenRuntime.fittedScale(tab,Double.POSITIVE_INFINITY,step,true,false);
            for (int i=0; i<tabs.size(); i++) {
                var button = widgets.get("s"+(2+i));
                assertEquals(tabScale,ScreenRuntime.fittedScale(button,tabScale/2,step,true,false));
                assertEquals(ScreenRuntime.fittedScale(tab,1,0,true,false),ScreenRuntime.fittedScale(button,.01,0,true,false));
            }
            assertTrue(widgets.get("s4").selected() && widgets.get("s4").litIsBright());
            double sideScale = ScreenRuntime.fittedScale(widgets.get("s0-name"),Double.POSITIVE_INFINITY,step,true,false);
            for (int i=0; i<12; i++) {
                String id = "s"+(i/2*9+i%2);
                assertTrue(widgets.containsKey(id+"-frame"));
                assertTrue(widgets.get(id+"-name").textHeight() > 0);
                assertEquals(sideScale,ScreenRuntime.fittedScale(widgets.get(id+"-name"),sideScale/2,step,true,false));
                assertEquals(ScreenRuntime.fittedScale(widgets.get("s0-name"),1,0,true,false),
                        ScreenRuntime.fittedScale(widgets.get(id+"-name"),.01,0,true,false));
            }
            var open = widgets.get("hub-body-66");
            var search = widgets.get("hub-body-67");
            assertTrue(open.u()+open.width() <= search.u());
            for (var action : List.of(open,search)) {
                assertTrue(action.width() >= tab.width() && action.height() >= tab.height());
                assertEquals(tab.textHeight(),action.textHeight());
                assertTrue(ScreenRuntime.textWidth((Component)action.text())*ScreenRuntime.PIXEL*tabScale <= action.width()*.96);
            }
        }
    }

    @Test void visibleTabSidebarAndInventoryTargetsFitAt1280x720() {
        var hub = mock(HubScreen.class);
        var cell = new HubScreen.Cell(Component.text("Cell"),null,click -> {});
        when(hub.cell(anyInt())).thenReturn(cell);
        when(hub.bodyCell(anyInt())).thenReturn(cell);
        when(hub.width()).thenReturn(11);
        when(hub.height()).thenReturn(7);
        when(hub.selectedLabel()).thenReturn(Component.text("Storage"));
        var bottom = new ArrayList<InventoryScreenLayout.Slot>();
        for (int i=0; i<36; i++) bottom.add(new InventoryScreenLayout.Slot(54+i,null,Component.empty(),List.of(),0,false));
        try (var localized = mockStatic(Localization.class)) {
            var service = mock(Localization.class);
            localized.when(Localization::get).thenReturn(service);
            when(service.core()).thenReturn(mock(Lang.class, i -> Component.text("Menu")));
            var profile = new ScreenProfile(1280./720,70,1);
            var layout = HubInventoryLayout.draw(hub,null,profile,bottom,null).layout();
            assertTrue(layout.width() <= profile.viewWidth() && layout.height() <= profile.viewHeight());
            var buttons = layout.widgets().stream().filter(ScreenWidget::clickable).toList();
            assertEquals(2+7+12+77+36, buttons.size());
            for (var b : buttons) {
                assertTrue(b.u() >= 0 && b.v() >= 0 && b.u()+b.width()<=layout.width() && b.v()+b.height()<=layout.height());
                for (var c : buttons) if (b!=c)
                    assertTrue(b.u()+b.width()<=c.u()+1e-10 || c.u()+c.width()<=b.u()+1e-10 ||
                            b.v()+b.height()<=c.v()+1e-10 || c.v()+c.height()<=b.v()+1e-10,
                            () -> b.id()+" overlaps "+c.id());
            }
        }
    }

    @Test void givenATabWithADockTile_whenDrawn_thenPinOrXSitsAtTheTopRightBesideTheChestWithoutOverlap() {
        var hub = mock(HubScreen.class);
        when(hub.width()).thenReturn(11);
        when(hub.height()).thenReturn(7);
        when(hub.selectedLabel()).thenReturn(Component.text("Quests"));
        try (var localized = mockStatic(Localization.class)) {
            var service = mock(Localization.class);
            localized.when(Localization::get).thenReturn(service);
            when(service.core()).thenReturn(mock(Lang.class, i -> Component.text("Menu")));
            for (boolean pinned : new boolean[] { false, true }) {
                when(hub.dockPin()).thenReturn(Optional.of(pinned));
                var widgets = new HashMap<String,ScreenWidget>();
                HubInventoryLayout.draw(hub,null,ScreenProfile.DEFAULT,List.of(),null).layout().widgets().forEach(w -> widgets.put(w.id(),w));
                var pin = widgets.get("dock-pin");
                assertNotNull(pin);
                assertTrue(pin.clickable());
                var chest = widgets.get("chest");
                var title = widgets.get("title");
                assertEquals(chest.v(), pin.v());
                assertTrue(pin.u() + pin.width() <= chest.u(), "left of the chest button");
                assertTrue(pin.u() > title.u() + title.width() * 0.9, "right of the heading");
            }
            when(hub.dockPin()).thenReturn(Optional.empty());
            assertTrue(HubInventoryLayout.draw(hub,null,ScreenProfile.DEFAULT,List.of(),null).layout().widgets().stream().noneMatch(w -> w.id().equals("dock-pin")));
        }
    }
}
