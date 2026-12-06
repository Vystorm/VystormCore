package Vystorm.vystorm_core.screen.internal;
import Vystorm.vystorm_core.screen.*;
import java.util.*;
import net.kyori.adventure.text.Component;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class TerminalLayoutTest {
    @Test void givenSmallAndWideWindows_whenFittingType_thenSnapWithinAvailableWidth() {
        for (int height : List.of(505, 720)) {
            double step = 2 * Math.tan(Math.toRadians(77) / 2) / height / ScreenRuntime.PIXEL;
            assertEquals(2.04, TerminalLayout.textScale(1.48 * step, 4 * step, step) / step, 1e-12);
            assertEquals(2.04, TerminalLayout.textScale(1.30 * step, 4 * step, step) / step, 1e-12);
            assertEquals(1.02, TerminalLayout.textScale(1.29 * step, 4 * step, step) / step, 1e-12);
            assertEquals(1.02, TerminalLayout.textScale(1.48 * step, 1.8 * step, step) / step, 1e-12);
            assertEquals(1.02, TerminalLayout.textScale(.906 * step, .906 * step, step) / step, 1e-12);
        }
    }

    @Test void quantities() {
        assertEquals(List.of("999","1k","1,2k","12k","1,1M"), List.of(999L,1000L,1200L,12000L,1100000L).stream().map(n -> TerminalLayout.amount(n,Locale.GERMAN)).toList());
        assertEquals("1.2k", TerminalLayout.amount(1200,Locale.US));
        assertEquals("1M",TerminalLayout.amount(999_999,Locale.US));
        assertEquals("9.2E",TerminalLayout.amount(Long.MAX_VALUE,Locale.US));
    }
    @Test void projection() {
        ItemStack icon = mock(ItemStack.class);
        when(icon.clone()).thenReturn(icon);
        var a = new StorageTerminal.Entry("a",icon,Component.text("Andesite Stone"),0,"BUILDING",List.of());
        var b = new StorageTerminal.Entry("b",icon,Component.text("Stone"),Long.MAX_VALUE,"BUILDING",List.of());
        assertEquals(List.of(b,a), TerminalLayout.select(List.of(a,b),"ALL","sToNe",TerminalLayout.Sort.AMOUNT));
        assertEquals(List.of(a,b), TerminalLayout.select(List.of(b,a),"BUILDING","",TerminalLayout.Sort.NAME));
    }
    @Test void clamping() {
        assertEquals(1, TerminalLayout.row(46,9,5,Long.MAX_VALUE));
        assertEquals(0, TerminalLayout.row(0,9,5,4));
        assertEquals(1, TerminalLayout.fraction(101,100));
        assertEquals(0, TerminalLayout.fraction(1,0));
    }
    @Test void givenBothProfiles_whenFoldedOrCrafting_thenRegionsFitAndAreDisjoint() {
        for (double aspect : List.of(1280./720,3840./1009)) {
            var profile = new ScreenProfile(aspect,70,1);
            for (boolean sidebar : List.of(false,true)) for (int size : List.of(0,2,3)) {
                var f = TerminalLayout.frame(profile,size != 0,sidebar);
                assertTrue(f.width() <= profile.viewWidth()*.920001 && f.height() <= profile.viewHeight()*.860001);
                var regions = new ArrayList<>(List.of(f.title(),f.chest(),f.close(),f.category(),f.search(),
                        f.sort(),f.capacityLabel(),f.capacityValue(),f.capacityBar(),f.scrollbar(),f.divider(),
                        f.pager(false),f.pager(true),f.footer()));
                if (sidebar) regions.add(new TerminalLayout.Rect(8*f.unit(),54*f.unit(),208*f.unit(),320*f.unit()));
                var track = f.scrollbar();
                double tile = f.stockCell(0).w();
                assertEquals(.5*tile,track.w(),1e-10);
                double arrowX = track.x()+(track.w()-tile)/2;
                double top = f.stock().y(), bottom = top+f.stock().h();
                for (boolean down : List.of(false,true)) {
                    var arrow = f.scrollArrow(down);
                    addSquare(regions,arrow);
                    assertEquals(tile,arrow.w(),1e-10);
                    assertEquals(arrowX,arrow.x(),1e-10);
                    assertEquals(down ? bottom-tile : top,arrow.y(),1e-10);
                }
                assertEquals(top+tile,track.y(),1e-10);
                assertEquals(bottom-tile,track.y()+track.h(),1e-10);
                for (int i=0;i<45;i++) addSquare(regions,f.stockCell(i));
                for (int i=0;i<36;i++) addSquare(regions,f.playerCell(i));
                for (int i=0;i<6;i++) regions.add(f.side(i));
                assertTrue(f.chest().x()+f.chest().w() < f.close().x());
                assertTrue(f.playerCell(27).y()-f.playerCell(18).y() > f.playerCell(18).y()-f.playerCell(9).y());
                if (size != 0) {
                    regions.addAll(List.of(f.gridTitle(),f.resultTitle(),f.arrow(size),f.recipeSearch()));
                    for (int slot : TerminalCraftPanel.cells(size)) addSquare(regions,f.craftCell(slot));
                    addSquare(regions,f.result(size));
                    for (int i=0;i<5;i++) regions.add(f.recipeRow(i));
                }
                for (int n=0;n<regions.size();n++) {
                    var r = regions.get(n);
                    assertTrue(r.x() >= 0 && r.y() >= 0 && r.x()+r.w() <= f.width() && r.y()+r.h() <= f.height());
                    for (var other : regions.subList(n+1,regions.size()))
                        assertTrue(r.x()+r.w() <= other.x()+1e-10 || other.x()+other.w() <= r.x()+1e-10
                                || r.y()+r.h() <= other.y()+1e-10 || other.y()+other.h() <= r.y()+1e-10,
                                () -> r+" overlaps "+other);
                }
            }
        }
    }

    private static void addSquare(List<TerminalLayout.Rect> regions, TerminalLayout.Rect r) {
        assertTrue(r.w()>0);
        assertEquals(r.w(),r.h(),1e-10);
        regions.add(r);
    }

    @Test void givenMixedAvailability_whenSorted_thenCraftableFirstAndAlphabeticalWithinGroups() {
        var icon = mock(ItemStack.class);
        when(icon.clone()).thenReturn(icon);
        var oak = new TerminalCrafting.Recipe("oak",icon,Component.text("Oak"),"");
        var birch = new TerminalCrafting.Recipe("birch",icon,Component.text("Birch"),"");
        var availableOak = new TerminalCraftPanel.CountedRecipe(oak,16);
        var availableBirch = new TerminalCraftPanel.CountedRecipe(birch,1);
        var absentBirch = new TerminalCraftPanel.CountedRecipe(birch,0);
        assertEquals(List.of(availableBirch,availableOak,absentBirch),List.of(absentBirch,availableOak,availableBirch)
                .stream().sorted(TerminalCraftPanel.CountedRecipe.ORDER).toList());
    }

    @Test void givenEmptyAndOccupiedCells_whenDrawn_thenHitBoxesHaveDistinctOpaqueFills() {
        var r = TerminalLayout.frame(ScreenProfile.DEFAULT,false).stockCell(0);
        var widgets = new ArrayList<ScreenWidget>();
        TerminalSession.tile(widgets,"empty",r,null,"");
        TerminalSession.tile(widgets,"occupied",r,org.bukkit.Material.STONE,"1");
        assertEquals(0xFF1F232B,widgets.get(0).restingFill());
        assertEquals(0xFF252A33,widgets.get(1).restingFill());
        assertTrue(widgets.get(0).clickable() && widgets.get(1).clickable());
    }

    @Test void givenProviderCapacityText_whenCompacted_thenOnlyPlainLargeNumbersShrink() {
        assertEquals("23k", TerminalLayout.compactNumber("23040", java.util.Locale.ROOT));
        assertEquals("974", TerminalLayout.compactNumber("974", java.util.Locale.ROOT));
        assertEquals("12.5 kg", TerminalLayout.compactNumber("12.5 kg", java.util.Locale.ROOT));
        assertEquals("", TerminalLayout.compactNumber(null, java.util.Locale.ROOT));
        assertEquals("1.2k", TerminalLayout.compactNumber("1234.5", java.util.Locale.ROOT));
    }
}
