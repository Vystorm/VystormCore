package Vystorm.vystorm_core.screen.html;

import Vystorm.vystorm_core.screen.html.internal.HtmlAssets;
import Vystorm.vystorm_core.screen.html.internal.HtmlFrame;
import Vystorm.vystorm_core.screen.html.internal.HtmlHit;
import Vystorm.vystorm_core.screen.html.internal.HtmlRenderException;
import Vystorm.vystorm_core.screen.html.internal.HtmlRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HtmlRendererTest {
    @TempDir Path data;

    private HtmlAssets assets(List<String> requested) {
        ClassLoader recording = new ClassLoader(getClass().getClassLoader()) {
            @Override public InputStream getResourceAsStream(String name) {
                requested.add(name);
                return super.getResourceAsStream(name);
            }
        };
        return HtmlAssets.of(recording, data);
    }

    private HtmlFrame render(String html) throws Exception {
        return new HtmlRenderer().render(html, "", assets(new ArrayList<>()), 1024, HtmlRenderer.Limits.DEFAULT);
    }

    private static HtmlHit hit(HtmlFrame frame, String id) {
        return frame.hits().stream().filter(h -> h.id().equals(id) || id.equals(h.name())).findFirst()
                .orElseThrow(() -> new AssertionError("no hit " + id + " in " + frame.hits()));
    }

    @Test
    void hitsCoverButtonsLinksAndInputs() throws Exception {
        HtmlFrame frame = render(RendererSpikeTest.reference());
        assertEquals(HtmlHit.Kind.BUTTON, hit(frame, "buy").kind());
        assertEquals(HtmlHit.Kind.LINK, hit(frame, "more").kind());
        assertEquals("#more", hit(frame, "more").value());
        assertEquals(HtmlHit.Kind.INPUT, hit(frame, "qty").kind());
        assertEquals("1", hit(frame, "qty").value());
        for (HtmlHit h : frame.hits()) {
            var b = h.box();
            assertTrue(b.width > 0 && b.height > 0 && b.x >= 0 && b.y >= 0
                    && b.x + b.width <= frame.page().getWidth() && b.y + b.height <= frame.page().getHeight(), h.toString());
        }
    }

    @Test
    void html5WithoutClosingTagsRenders() throws Exception {
        HtmlFrame frame = render("<!DOCTYPE html><p>One<br>two<p>three <input name=a value=x><button id=b>Go</button>");
        assertTrue(frame.page().getHeight() > 0);
        assertEquals(HtmlHit.Kind.INPUT, hit(frame, "a").kind());
        assertEquals(HtmlHit.Kind.BUTTON, hit(frame, "b").kind());
    }

    @Test
    void scriptsAreIgnored() throws Exception {
        String page = "<html><body><p id='t'>Original</p>%s</body></html>";
        BufferedImage without = render(String.format(page, "")).page();
        BufferedImage with = render(String.format(page,
                "<script>document.getElementById('t').textContent='Changed';document.body.style.background='red'</script>")).page();
        assertImagesEqual(without, with);
    }

    @Test
    void externalAndEscapingUrlsLoadNothing() throws Exception {
        Path outside = data.getParent().resolve("outside-" + System.nanoTime() + ".png");
        Files.write(outside, png(4, 4, 0xFF0000));
        List<String> requested = new ArrayList<>();
        try (ServerSocket server = new ServerSocket(0)) {
            server.setSoTimeout(300);
            String html = "<html><head><link rel='stylesheet' href='http://127.0.0.1:" + server.getLocalPort() + "/s.css'></head><body>"
                    + "<img src='http://127.0.0.1:" + server.getLocalPort() + "/a.png'>"
                    + "<img src='https://example.com/a.png'>"
                    + "<img src='file:" + outside + "'>"
                    + "<img src='../" + outside.getFileName() + "'>"
                    + "<img src='/etc/passwd'></body></html>";
            new HtmlRenderer().render(html, "", assets(requested), 1024, HtmlRenderer.Limits.DEFAULT);
            assertThrows(SocketTimeoutException.class, server::accept, "renderer opened a network connection");
        } finally {
            Files.deleteIfExists(outside);
        }
        assertTrue(requested.stream().noneMatch(r -> r.contains("..") || r.contains("passwd") || r.contains("http")), requested.toString());
        assertTrue(HtmlAssets.of(getClass().getClassLoader(), data).load("../" + outside.getFileName()).isEmpty());
        assertTrue(HtmlAssets.of(getClass().getClassLoader(), data).load("https://example.com/a.png").isEmpty());
    }

    @Test
    void dataFolderAndDataUriImagesRender() throws Exception {
        Files.write(data.resolve("red.png"), png(20, 20, 0xFF0000));
        String green = "data:image/png;base64," + Base64.getEncoder().encodeToString(png(20, 20, 0x00FF00));
        HtmlFrame frame = render("<html><body style='margin:0;background:#000'><img src='red.png' width='20' height='20'/>"
                + "<img src='" + green + "' width='20' height='20'/></body></html>");
        assertEquals(0xFF0000, frame.page().getRGB(10, 10) & 0xFFFFFF, "data-folder image");
        assertEquals(0x00FF00, frame.page().getRGB(30, 10) & 0xFFFFFF, "data: image");
    }

    @Test
    void limitsStopHugeDocuments() {
        String huge = "<html><body><p>" + "x".repeat(2_000_000) + "</p></body></html>";
        var tooLarge = assertThrows(HtmlRenderException.class,
                () -> new HtmlRenderer().render(huge, "", assets(new ArrayList<>()), 1024, HtmlRenderer.Limits.DEFAULT));
        assertTrue(tooLarge.getMessage().contains("too large"), tooLarge.getMessage());
        var tight = new HtmlRenderer.Limits(200_000, 8 * 1016 * 4, 1_000_000L);
        long start = System.nanoTime();
        var tooSlow = assertThrows(HtmlRenderException.class,
                () -> new HtmlRenderer().render(RendererSpikeTest.reference(), "", assets(new ArrayList<>()), 1024, tight));
        assertTrue(tooSlow.getMessage().contains("too slow"), tooSlow.getMessage());
        assertTrue(System.nanoTime() - start < 200_000_000L, "gave up too late");
    }

    @Test
    void pagesTallerThanTheLimitAreRefusedBeforePainting() {
        var limits = new HtmlRenderer.Limits(200_000, 8192, 5_000_000_000L);
        var tall = assertThrows(HtmlRenderException.class, () -> new HtmlRenderer().render(
                "<html><body><div style='height:170000px'>x</div></body></html>", "", assets(new ArrayList<>()), 768, limits));
        assertTrue(tall.getMessage().contains("too tall"), tall.getMessage());
        assertEquals(8192, HtmlRenderer.Limits.DEFAULT.maxHeightPx());
    }

    @Test
    void checkboxesCarryTheirState() throws Exception {
        HtmlFrame frame = render("<input type='checkbox' name='a' value='1' checked><input type='checkbox' name='b'><input type='radio' name='r' value='x'>");
        assertEquals(HtmlHit.Kind.CHECKBOX, hit(frame, "a").kind());
        assertTrue(hit(frame, "a").checked());
        assertFalse(hit(frame, "b").checked());
        assertEquals(HtmlHit.Kind.RADIO, hit(frame, "r").kind());
    }

    @Test
    void brokenAssetPathsLoadNothingInsteadOfFailingTheRender() throws Exception {
        HtmlFrame frame = render("<img src='100%.png'><img src='a\u0000b.png'><p>still here</p>");
        assertTrue(frame.page().getHeight() > 0);
        assertTrue(HtmlAssets.of(getClass().getClassLoader(), data).load("100%.png").isEmpty());
    }

    @Test
    void cssArgumentIsApplied() throws Exception {
        HtmlFrame frame = new HtmlRenderer().render("<html><body><div>x</div></body></html>", "body{margin:0} div{height:20px;background:#0000ff}",
                assets(new ArrayList<>()), 200, HtmlRenderer.Limits.DEFAULT);
        assertEquals(200, frame.page().getWidth());
        assertEquals(0x0000FF, frame.page().getRGB(150, 2) & 0xFFFFFF, "no page margin, author CSS applied");
    }

    @Test
    void fieldValuesAreDrawnIntoTheirBoxes() throws Exception {
        String page = "<html><body style='margin:0'><input name='q' value='%s' style='width:200px;height:30px;font-size:18px'/></body></html>";
        HtmlFrame empty = render(String.format(page, ""));
        HtmlFrame filled = render(String.format(page, "Hello"));
        var box = hit(filled, "q").box();
        int differing = 0;
        for (int y = box.y; y < box.y + box.height; y++)
            for (int x = box.x; x < box.x + box.width; x++)
                if (empty.page().getRGB(x, y) != filled.page().getRGB(x, y)) differing++;
        assertTrue(differing > 30, "value text not drawn (" + differing + " px differ)");
    }

    @Test
    void bodyBackgroundCoversTheWholePageLikeInABrowser() throws Exception {
        HtmlFrame frame = render("<html><head><style>body{background:#1e2230;margin:20px}</style></head><body><p>x</p></body></html>");
        int w = frame.page().getWidth(), h = frame.page().getHeight();
        for (int[] p : new int[][] { {0, 0}, {w - 1, 0}, {0, h - 1}, {w - 1, h - 1}, {w / 2, 2} })
            assertEquals(0x1E2230, frame.page().getRGB(p[0], p[1]) & 0xFFFFFF, "pixel " + p[0] + "," + p[1]);
    }

    @Test
    void genericFamiliesUseTheBundledFont() throws Exception {
        String page = "<html><body style='margin:0'><p style=\"font-family:%s;font-size:30px\">Abc Qwerty</p></body></html>";
        BufferedImage bundled = render(String.format(page, "'Vystorm Sans'")).page();
        for (String family : new String[] {"sans-serif", "serif", "monospace", "Arial", "Times New Roman", "unknown-font"})
            assertImagesEqual(bundled, render(String.format(page, family)).page());
    }

    @Test
    void italicTextUsesTheObliqueFace() throws Exception {
        String page = "<html><body style='margin:0'><p style='font-size:30px'>%s</p></body></html>";
        assertNotEquals(fingerprint(render(String.format(page, "Kursiv")).page()), fingerprint(render(String.format(page, "<i>Kursiv</i>")).page()));
    }

    private static long fingerprint(BufferedImage image) {
        long sum = 0;
        for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) sum = sum * 31 + image.getRGB(x, y);
        return sum;
    }

    @Test
    void sameInputSameImage() throws Exception {
        assertImagesEqual(render(RendererSpikeTest.reference()).page(), render(RendererSpikeTest.reference()).page());
    }

    private static void assertImagesEqual(BufferedImage a, BufferedImage b) {
        assertEquals(a.getWidth(), b.getWidth());
        assertEquals(a.getHeight(), b.getHeight());
        for (int y = 0; y < a.getHeight(); y++)
            for (int x = 0; x < a.getWidth(); x++)
                if (a.getRGB(x, y) != b.getRGB(x, y)) fail("pixel " + x + "," + y + " differs");
    }

    static byte[] png(int w, int h, int rgb) throws Exception {
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) image.setRGB(x, y, rgb);
        var out = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image, "png", out);
        return out.toByteArray();
    }
}
