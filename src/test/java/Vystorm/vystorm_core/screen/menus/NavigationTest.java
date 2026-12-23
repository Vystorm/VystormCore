package Vystorm.vystorm_core.screen.menus;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class NavigationTest {
    @Test void givenPagingNamesInManyLanguages_whenClassified_thenRecognised() {
        assertEquals(Navigation.NEXT, Navigation.classify("ARROW", "Next Page"));
        assertEquals(Navigation.NEXT, Navigation.classify("PAPER", "Nächste Seite"));
        assertEquals(Navigation.NEXT, Navigation.classify("PLAYER_HEAD", "Weiter →"));
        assertEquals(Navigation.NEXT, Navigation.classify("ARROW", ">>"));
        assertEquals(Navigation.NEXT, Navigation.classify("ARROW", "Следующая"));
        assertEquals(Navigation.PREVIOUS, Navigation.classify("ARROW", "Previous page (1/3)"));
        assertEquals(Navigation.PREVIOUS, Navigation.classify("ARROW", "« "));
        assertEquals(Navigation.PREVIOUS, Navigation.classify("ARROW", "Página anterior"));
        assertEquals(Navigation.BACK, Navigation.classify("OAK_DOOR", "Back"));
        assertEquals(Navigation.BACK, Navigation.classify("OAK_DOOR", "Zurück"));
        assertEquals(Navigation.CLOSE, Navigation.classify("BARRIER", "Close menu"));
        assertEquals(Navigation.CLOSE, Navigation.classify("BARRIER", "Exit"));
        assertEquals(Navigation.CLOSE, Navigation.classify("BARRIER", "✖"));
    }

    @Test void givenOrdinaryTiles_whenClassified_thenNull() {
        assertNull(Navigation.classify("DIAMOND", "Diamond"));
        assertNull(Navigation.classify("BLACK_WOOL", "Background"), "back only as a whole word");
        assertNull(Navigation.classify("BOOK", "Context"));
        assertNull(Navigation.classify("BOOK", "Next quest: mine 30 iron ore in the deep caves"), "long text is a tile");
        assertNull(Navigation.classify("ARROW", ""));
        assertNull(Navigation.classify("ARROW", null));
        assertNull(Navigation.classify("ARROW", "Arrows x64"));
    }
}
