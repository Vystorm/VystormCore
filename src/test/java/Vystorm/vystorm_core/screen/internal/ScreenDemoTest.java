package Vystorm.vystorm_core.screen.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.screen.ScreenLayout;
import Vystorm.vystorm_core.screen.ScreenWidget;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class ScreenDemoTest {
    @Test void givenDemo_thenLayoutHasThreeButtonsAndOneInput() {
        Lang lang = mock(Lang.class);
        when(lang.component(any(org.bukkit.command.CommandSender.class), anyString(), any(Object[].class))).thenReturn(Component.text("x"));
        ScreenLayout layout = ScreenDemo.layout(lang, mock(Player.class));
        assertEquals(3, layout.widgets().stream().filter(w -> w.kind() == ScreenWidget.Kind.BUTTON).count());
        assertEquals(1, layout.widgets().stream().filter(w -> w.kind() == ScreenWidget.Kind.INPUT).count());
        for (ScreenWidget w : layout.widgets()) {
            assertTrue(w.u() >= 0 && w.u() + w.width() <= layout.width() + 1e-9, w.id() + " inside horizontally");
            assertTrue(w.v() >= 0 && w.v() + w.height() <= layout.height() + 1e-9, w.id() + " inside vertically");
        }
    }

    @Test void givenHtmlDemo_thenBundledPageRendersWithButtonLinkAndField() throws Exception {
        String html;
        try (var in = getClass().getResourceAsStream("/screens/html/demo.html")) { html = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8); }
        var frame = new Vystorm.vystorm_core.screen.html.internal.HtmlRenderer().render(html, "",
                Vystorm.vystorm_core.screen.html.internal.HtmlAssets.of(getClass().getClassLoader(), null), 768,
                Vystorm.vystorm_core.screen.html.internal.HtmlRenderer.Limits.DEFAULT);
        var kinds = frame.hits().stream().map(h -> h.kind()).collect(java.util.stream.Collectors.toSet());
        assertTrue(kinds.containsAll(java.util.Set.of(Vystorm.vystorm_core.screen.html.internal.HtmlHit.Kind.BUTTON,
                Vystorm.vystorm_core.screen.html.internal.HtmlHit.Kind.LINK, Vystorm.vystorm_core.screen.html.internal.HtmlHit.Kind.INPUT)), kinds.toString());
        assertTrue(frame.page().getHeight() > 508, "long enough to scroll on the default 6x4 canvas");
    }

    @Test void givenHtmlDemoMode_thenColourModeOverrideParsed() {
        assertEquals(java.util.Optional.of(Vystorm.vystorm_core.screen.html.internal.HtmlColourMode.TRUECOLOR), ScreenDemo.htmlMode("truecolor"));
        assertEquals(java.util.Optional.empty(), ScreenDemo.htmlMode(null));
        assertEquals(java.util.Optional.empty(), ScreenDemo.htmlMode("dark"));
    }
}
