package Vystorm.vystorm_core.screen.html;

import Vystorm.vystorm_core.screen.ScreenLayout;
import Vystorm.vystorm_core.screen.ScreenWidget;
import Vystorm.vystorm_core.screen.html.internal.HtmlFallbackLayout;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class HtmlFallbackLayoutTest {
    private static List<ScreenLayout> pages(String html) {
        return HtmlFallbackLayout.pages(Jsoup.parse(html), Map.of(), 1.25, 1.0);
    }

    private static List<String> texts(ScreenLayout page) {
        return page.widgets().stream().map(w -> String.valueOf(w.text())).toList();
    }

    @Test
    void buttonsKeepIds() throws Exception {
        ScreenLayout page = pages(RendererSpikeTest.reference()).getFirst();
        var buy = page.widgets().stream().filter(w -> w.id().equals("buy")).findFirst().orElseThrow();
        assertEquals(ScreenWidget.Kind.BUTTON, buy.kind());
        assertEquals("Kaufen", String.valueOf(buy.text()));
        assertEquals(ScreenWidget.Kind.BUTTON, page.widgets().stream().filter(w -> w.id().equals("more")).findFirst().orElseThrow().kind());
        var qty = page.widgets().stream().filter(w -> w.id().equals("el-3")).findFirst().orElseThrow();
        assertEquals(ScreenWidget.Kind.INPUT, qty.kind());
        assertTrue(String.valueOf(qty.text()).contains("1"), "field shows its value: " + qty.text());
    }

    @Test
    void readingOrderPreserved() {
        List<String> texts = texts(pages("<h1>Title</h1><p>First</p><button id='b'>Go</button><p>Last</p>").getFirst());
        assertTrue(texts.indexOf("Title") < texts.indexOf("First"), texts.toString());
        assertTrue(texts.indexOf("First") < texts.indexOf("Go"), texts.toString());
        assertTrue(texts.indexOf("Go") < texts.indexOf("Last"), texts.toString());
    }

    @Test
    void longDocumentsPaginate() {
        StringBuilder html = new StringBuilder();
        for (int i = 0; i < 60; i++) html.append("<p>Line ").append(i).append("</p>");
        List<ScreenLayout> pages = pages(html.toString());
        assertTrue(pages.size() > 1);
        assertTrue(pages.getFirst().widgets().stream().anyMatch(w -> w.id().equals(HtmlFallbackLayout.NEXT)));
        assertTrue(pages.getLast().widgets().stream().anyMatch(w -> w.id().equals(HtmlFallbackLayout.BACK)));
        assertTrue(pages.getLast().widgets().stream().noneMatch(w -> w.id().equals(HtmlFallbackLayout.NEXT)));
        for (ScreenLayout page : pages)
            for (ScreenWidget w : page.widgets()) assertTrue(w.v() + w.height() <= page.height() + 1e-9, "inside the page: " + w);
        assertEquals(60, pages.stream().mapToLong(p -> p.widgets().stream().filter(w -> String.valueOf(w.text()).startsWith("Line")).count()).sum());
    }
}
