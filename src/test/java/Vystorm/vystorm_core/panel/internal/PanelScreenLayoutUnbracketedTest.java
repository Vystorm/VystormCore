package Vystorm.vystorm_core.panel.internal;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.screen.internal.ScreenListLayout;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.junit.jupiter.api.Test;

class PanelScreenLayoutUnbracketedTest {
    @Test
    void givenChatLinkCaption_whenShownInAListRow_thenTheBracketsAreDropped() {
        Component shown = PanelScreenLayout.unbracketed(Component.text("[Not now]").color(TextColor.color(0x55FF55)));
        assertEquals("Not now", ScreenListLayout.plainText(shown));
        assertEquals(0x55FF55, shown.color().value(), "keeps its colour");
        assertEquals("[a] and [b]", ScreenListLayout.plainText(PanelScreenLayout.unbracketed(Component.text("[a] and [b]"))), "two links stay as written");
        assertEquals("Refresh", ScreenListLayout.plainText(PanelScreenLayout.unbracketed(Component.text("Refresh"))));
        assertEquals("[]", ScreenListLayout.plainText(PanelScreenLayout.unbracketed(Component.text("[]"))));
    }
}
