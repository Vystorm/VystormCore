package Vystorm.vystorm_core.screen.html;

import com.openhtmltopdf.java2d.api.BufferedImagePageProcessor;
import com.openhtmltopdf.java2d.api.Java2DRendererBuilder;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Smoke test for the HTML renderer Core uses for HTML screens (decision in the HTML screens design). */
class RendererSpikeTest {
    static String reference() throws Exception {
        try (var in = RendererSpikeTest.class.getResourceAsStream("/html/reference.html")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    static BufferedImage render(String html, int width) throws Exception {
        var pages = new BufferedImagePageProcessor(BufferedImage.TYPE_INT_RGB, 1.0);
        var builder = new Java2DRendererBuilder();
        builder.withHtmlContent(html, null);
        builder.useFastMode();
        builder.useDefaultPageSize(width / 72f * 25.4f, 2000 / 72f * 25.4f, Java2DRendererBuilder.PageSizeUnits.MM); // Java2D lays out at 72 dpi: 1 CSS px = 1 image px
        builder.toSinglePage(pages);
        builder.runFirstPage();
        return pages.getPageImages().get(0);
    }

    @Test
    void rendersReferencePageWithin500ms() throws Exception {
        String html = reference();
        render(html, 1024); // warm-up
        long start = System.nanoTime();
        BufferedImage page = render(html, 1024);
        long millis = (System.nanoTime() - start) / 1_000_000;
        assertTrue(page.getHeight() > 0 && page.getWidth() >= 1000, "page " + page.getWidth() + "x" + page.getHeight());
        assertTrue(millis < 500, "render took " + millis + " ms");
    }

    @Test
    void elementBoxesCanBeReadAfterLayout() throws Exception {
        var pages = new BufferedImagePageProcessor(BufferedImage.TYPE_INT_RGB, 1.0);
        var builder = new Java2DRendererBuilder();
        builder.withHtmlContent(reference(), null);
        builder.useFastMode();
        builder.useDefaultPageSize(1024 / 72f * 25.4f, 2000 / 72f * 25.4f, Java2DRendererBuilder.PageSizeUnits.MM);
        builder.toSinglePage(pages);
        try (var renderer = builder.buildJava2DRenderer()) {
            renderer.layout();
            var rootField = renderer.getClass().getDeclaredField("_root");
            rootField.setAccessible(true);
            var root = (com.openhtmltopdf.render.BlockBox) rootField.get(renderer);
            renderer.writeSinglePage();
            BufferedImage page = pages.getPageImages().get(0);
            var doc = root.getElement().getOwnerDocument();
            for (String id : new String[] {"buy", "more"}) {
                var element = doc.getElementById(id);
                if (element == null) element = find(doc.getDocumentElement(), "id", id);
                assertNotNull(element, id);
                var boxes = root.getElementBoxes(element);
                assertTrue(!boxes.isEmpty(), "no box for " + id);
                var box = boxes.get(0);
                double scale = (double) page.getWidth() / root.getWidth();
                int x = (int) (box.getAbsX() * scale), y = (int) (box.getAbsY() * scale);
                int boxWidth = box instanceof com.openhtmltopdf.render.InlineLayoutBox inline ? inline.getInlineWidth() : box.getWidth();
                int w = (int) (boxWidth * scale), h = (int) (box.getHeight() * scale);
                System.out.println(id + " box " + x + "," + y + " " + w + "x" + h + " in " + page.getWidth() + "x" + page.getHeight());
                assertTrue(w > 0 && h > 0 && x >= 0 && y >= 0 && x + w <= page.getWidth() && y + h <= page.getHeight(), id);
            }
            var input = find(doc.getDocumentElement(), "name", "qty");
            assertNotNull(input, "qty");
            assertTrue(!root.getElementBoxes(input).isEmpty(), "no box for qty");
        }
    }

    private static org.w3c.dom.Element find(org.w3c.dom.Element at, String attr, String value) {
        if (value.equals(at.getAttribute(attr))) return at;
        for (var n = at.getFirstChild(); n != null; n = n.getNextSibling())
            if (n instanceof org.w3c.dom.Element e) { var hit = find(e, attr, value); if (hit != null) return hit; }
        return null;
    }
}
