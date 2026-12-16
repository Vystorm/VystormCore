package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core.hub.internal.*;
import Vystorm.vystorm_core.lang.Localization;
import Vystorm.vystorm_core.screen.*;
import java.util.*;
import Vystorm.vystorm_core.screen.internal.TerminalLayout.Rect;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

/** Mockup coordinates in a 900 x 720 frame, scaled as a unit like the storage terminal. */
final class HubInventoryLayout {
    static InventoryScreenLayout.Result draw(HubScreen hub, Player player, ScreenProfile profile,
            List<InventoryScreenLayout.Slot> bottom, Object cursor) {
        return draw(hub,player,profile,bottom,cursor,0);
    }

    /**
     * {@code pixel}: one screen pixel in panel units (0 = unknown). Rules are at least one pixel thick, frame edges one and
     * a half: on a small or very wide window (1920 x 505) one mockup unit is about half a pixel, and the rasteriser dropped
     * the hotbar row's bottom edge, so the row looked cut off. A frame edge is the gap between two boxes whose drawn edges
     * are off by a fraction of a pixel; in real 26.2 and 26.3 clients an edge of exactly one pixel still dropped out there.
     */
    static InventoryScreenLayout.Result draw(HubScreen hub, Player player, ScreenProfile profile,
            List<InventoryScreenLayout.Slot> bottom, Object cursor, double pixel) {
        boolean equipment = hub.cell(0) != null;
        double contentLeft = equipment ? 262 : 18;
        double pitch = equipment ? 55 : 78;
        double panelWidth = 900;
        // A densely packed action row can require a wider panel. Scale the whole frame together.
        for (int row=0; row<hub.height(); row++) {
            double required = contentLeft + 18;
            for (int col=0; col<hub.width(); col++) required += span(hub.bodyCell(row*hub.width()+col),pitch);
            panelWidth = Math.max(panelWidth,required);
        }
        boolean inventoryTab = hub.inventoryTab();
        double panelHeight = inventoryTab ? 480 : 720;
        double u = Math.min(profile.scale()*.002, Math.min(profile.viewWidth()*.92/panelWidth, profile.viewHeight()*.86/panelHeight));
        double line = Math.max(u,pixel), border = 1.5*pixel;
        var out = new ArrayList<ScreenWidget>();
        var hints = new HashMap<String,Component>();
        var lang = Localization.get().core();
        out.add(ScreenWidget.fill("hub-base",0,0,panelWidth*u,panelHeight*u,0xFF1B1F27));
        out.add(ScreenWidget.label("title",18*u,12*u,588*u,30*u,lang.component(player,"hub.heading","tab",hub.selectedLabel()))
                .withAlign(ScreenWidget.Align.START));
        // 0.82.0: pin/X of the tab's HUD dock tiles, at the top right beside the chest button
        if (hub.dockPin() != null && hub.dockPin().isPresent()) out.add(ScreenWidget.button("dock-pin",(panelWidth-272)*u,12*u,80*u,30*u,
                lang.component(player,hub.dockPin().get() ? "hub.dock-unpin" : "hub.dock-pin")).withTextHeight(18*u)
                .withSelected(hub.dockPin().get()).withHighlight(0xFFE3B04B));
        out.add(ScreenWidget.button("chest",(panelWidth-186)*u,12*u,65*u,30*u,lang.component(player,"screen.inventory.chest")).withTextHeight(18*u));
        out.add(ScreenWidget.button("close",(panelWidth-109)*u,12*u,91*u,30*u,lang.component(player,"menu.screen.close")).withTextHeight(18*u));
        out.add(ScreenWidget.fill("tab-rule",18*u,84*u,(panelWidth-36)*u,2*u,0xFFE3B04B));
        if (equipment) out.add(ScreenWidget.label("equipment",22*u,98*u,210*u,22*u,lang.component(player,"hub.equipment"))
                .withAlign(ScreenWidget.Align.START));
        for (int raw=0; raw<(hub.compact() ? 27 : 54); raw++) {
            if (raw>=9 && raw%9>=2) continue;
            var cell = hub.cell(raw);
            int col = raw%9, row = raw/9;
            boolean side = col<2;
            if (cell == null && !(side && equipment && !hub.vanillaSidebar())) continue;
            double x = side ? 24+col*106 : 18+(col-2)*120;
            double y = side ? 124+row*50 : 52;
            double width = side ? 100 : 116;
            double height = side ? 44 : 32;
            if (side && hub.vanillaSidebar()) {
                x = 24;
                y = 124+(row*2+col)*50;
                width = 206;
            }
            String id = InventoryScreenLayout.slotId(raw);
            if (side) {
                InventoryScreenLayout.sidebarCell(out,id,new Rect(x*u,y*u,width*u,height*u),
                        cell == null ? null : cell.icon(),cell == null ? null : cell.label(),cell != null,border);
            } else {
                out.add(ScreenWidget.button(id,x*u,y*u,width*u,height*u,cell.label()).withTextHeight(18*u)
                        .withSelected(hub.selectedSlot(raw)).withFill(0xFF252A33).withHighlight(0xFFE3B04B));
            }
            if (cell != null && cell.label()!=null) hints.put(id,cell.label());
            else if (cell != null && cell.icon()!=null) hints.put(id,InventoryScreens.slot(raw,cell.icon()).name());
        }
        for (int row=0; row<hub.height(); row++) {
            // Reserve room from the right, then place controls as close as possible to their canvas column.
            double[] positions = new double[hub.width()+1];
            positions[hub.width()] = panelWidth-18;
            for (int col=hub.width()-1; col>=0; col--)
                positions[col] = positions[col+1]-span(hub.bodyCell(row*hub.width()+col),pitch);
            double left = contentLeft;
            for (int col=0; col<hub.width(); col++) {
                positions[col] = Math.clamp(contentLeft+col*pitch,left,positions[col]);
                left = positions[col]+span(hub.bodyCell(row*hub.width()+col),pitch);
            }
            for (int col=0; col<hub.width(); col++) {
                int i = row*hub.width()+col;
                var cell = hub.bodyCell(i);
                if (cell == null) continue;
                double x = positions[col]*u, y = (96+row*50)*u;
                double w = (span(cell,pitch)-4)*u, height = 46*u;
                String id = "hub-body-"+i;
                if (cell.label()!=null && cell.icon()==null && cell.click()==null) {
                    int next = col+1;
                    while (next<hub.width() && hub.bodyCell(row*hub.width()+next)==null) next++;
                    w = (positions[next]-positions[col]-4)*u;
                    out.add(ScreenWidget.label(id,x,y,cell.value()==null ? w : w*.68,height,cell.label())
                            .withAlign(ScreenWidget.Align.START).withTextHeight(14*u));
                    if (cell.value()!=null) out.add(ScreenWidget.label(id+"-value",x+w*.68,y,w*.32,height,cell.value())
                            .withAlign(ScreenWidget.Align.END).withTextHeight(14*u));
                } else if (action(cell)) {
                    out.add(ScreenWidget.button(id,x,y,w,32*u,cell.label()).withTextHeight(18*u).withFill(0xFF252A33));
                    hints.put(id,cell.label());
                } else {
                    var r = TerminalSession.framed(out,id,new Rect(x,y,w,height),InventoryScreenLayout.LINE,border);
                    var icon = cell.icon();
                    if (icon != null && icon.getType().isAir()) icon = null;
                    TerminalSession.tile(out,id,r,icon,icon != null && icon.getAmount()>1 ? String.valueOf(icon.getAmount()) : "",
                            cell.click()!=null);
                    if (cell.label()!=null) {
                        TerminalSession.label(out,id+"-name",r.part(0,.65,1,.35),cell.label());
                        hints.put(id,cell.label());
                    } else if (icon != null) hints.put(id,InventoryScreens.slot(i,icon).name());
                }
            }
        }
        // 0.88.1: with the equipment column the grid sits in the content column on every tab (it was centred on the whole
        // panel on the other tabs: it moved sideways between tabs and looked shifted against the equipment column)
        double gridCenter = inventoryTab || equipment ? (contentLeft + panelWidth) / 2 : panelWidth / 2;
        double gridTop = inventoryTab ? 150 : 484;
        out.add(ScreenWidget.label("player-title",(gridCenter-82)*u,(gridTop-30)*u,164*u,24*u,lang.component(player,"hub.inventory"))
                .withTextHeight(16*u));
        double ruleWidth = panelWidth-gridCenter-100;
        out.add(ScreenWidget.fill("inventory-rule-left",(gridCenter-82-ruleWidth)*u,(gridTop-18)*u,ruleWidth*u,line,0xFFE3B04B));
        out.add(ScreenWidget.fill("inventory-rule-right",(gridCenter+82)*u,(gridTop-18)*u,ruleWidth*u,line,0xFFE3B04B));
        double inventoryLeft = gridCenter-214;
        for (int i=0; i<bottom.size(); i++) {
            var slot = bottom.get(i);
            String id = InventoryScreenLayout.slotId(slot.index());
            boolean marked = i>=27 && slot.icon() instanceof org.bukkit.inventory.ItemStack stack && HubItem.marked(stack);
            var box = new Rect((inventoryLeft+i%9*48)*u,(gridTop+i/9*48+(i>=27 ? 6 : 0))*u,44*u,44*u);
            var inner = TerminalSession.framed(out,id,box,marked ? 0xFFE3B04B : InventoryScreenLayout.LINE,border);
            TerminalSession.tile(out,id,inner,slot.icon(),slot.amount()>1 ? String.valueOf(slot.amount()) : "");
            if (slot.icon()!=null) hints.put(id,InventoryScreenLayout.hint(slot));
        }
        TerminalSession.fill(out,"hotbar-line",new Rect(inventoryLeft*u,(gridTop+146)*u,428*u,line),InventoryScreenLayout.LINE);
        InventoryScreenLayout.carried(out,cursor,48*u);
        Component hint = lang.component(player,"hub.hint");
        out.add(ScreenWidget.label("hint",18*u,(panelHeight-26)*u,864*u,22*u,hint).withAlign(ScreenWidget.Align.START));
        return new InventoryScreenLayout.Result(new ScreenLayout(panelWidth*u,panelHeight*u,out),hints,hint);
    }

    private static boolean action(HubScreen.Cell cell) {
        return cell.label()!=null && cell.icon()==null && cell.click()!=null;
    }

    /**
     * 0.88.1: an action button is as wide as its label needs (at least 140, at most 360 frame units), so names like
     * "Bestiary notes" are no longer cut to "Bestiary no…". The label is drawn 18 units high: 1.44 units per font pixel
     * (PIXEL x preferred scale); the hub's fixed text size is snapped up to whole screen pixels by up to 1.57 x
     * (TerminalLayout.textScale: 1.3 steps become 2), on the owner's 3840 x 1009 window 1.28 x. Hence 2.3 per pixel.
     */
    static double actionWidth(Component label) {
        int px;
        try { px = ScreenRuntime.textWidth(label); } catch (RuntimeException | LinkageError unknown) { return 140; }
        return Math.clamp(px * 2.3 + 16, 140, 360);
    }

    private static double span(HubScreen.Cell cell, double pitch) {
        if (cell == null) return 0;
        return action(cell) ? actionWidth(cell.label()) : pitch;
    }
}
